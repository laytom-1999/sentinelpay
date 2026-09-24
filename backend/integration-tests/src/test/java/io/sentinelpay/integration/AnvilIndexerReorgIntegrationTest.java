package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.chain.indexer.BlockCursorStore;
import io.sentinelpay.chain.indexer.CanonicalBlockTracker;
import io.sentinelpay.chain.indexer.ChainEventStore;
import io.sentinelpay.chain.indexer.IndexedChainEvent;
import io.sentinelpay.chain.indexer.IndexingRunResult;
import io.sentinelpay.chain.indexer.JdbcBlockCursorStore;
import io.sentinelpay.chain.indexer.JdbcCanonicalBlockStore;
import io.sentinelpay.chain.indexer.JdbcChainEventStore;
import io.sentinelpay.chain.indexer.PaymentRouterEventParser;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.chain.indexer.SafeBlockRangePlanner;
import io.sentinelpay.chain.indexer.SafeChainEventIndexer;
import io.sentinelpay.chain.indexer.Web3jBlockHeaderSource;
import io.sentinelpay.chain.indexer.Web3jChainLogSource;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameter;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.Request;
import org.web3j.protocol.core.Response;
import org.web3j.protocol.core.methods.response.BooleanResponse;
import org.web3j.protocol.core.methods.response.EthBlock;
import org.web3j.protocol.core.methods.response.EthGasPrice;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Numeric;

/**
 * Real Anvil + PostgreSQL end-to-end: JDBC-backed indexing, restart continuation, and an
 * evm_revert-driven reorg that keeps orphaned evidence and rescans from the common ancestor.
 */
@Testcontainers(disabledWithoutDocker = true)
class AnvilIndexerReorgIntegrationTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final BigInteger PAYMENT_AMOUNT = BigInteger.valueOf(1_000_000);
  private static final String RECIPIENT = "0x3333333333333333333333333333333333333333";
  // Foundry/Anvil publicly documented default accounts; valid only for this throw-away container.
  private static final String DEPLOYER_KEY =
      "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
  private static final String PAYER_KEY =
      "0x59c6995e998f97a5a0044966f0945389dc9e86dae88c7a8412f4603b6b78690d";

  @Container
  static final GenericContainer<?> ANVIL =
      new GenericContainer<>("ghcr.io/foundry-rs/foundry:v1.7.1")
          .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint("anvil"))
          .withCommand("--host", "0.0.0.0", "--port", "8545", "--chain-id", "31337")
          .withExposedPorts(8545)
          .waitingFor(Wait.forLogMessage(".*Listening on.*", 1));

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  private static Web3j web3j;
  private static HttpService httpService;
  private static EvmAddress usdcAddress;
  private static EvmAddress routerAddress;
  private static PGSimpleDataSource dataSource;

  @BeforeAll
  static void deployLocalContracts() throws Exception {
    httpService = new HttpService(anvilRpcUrl());
    web3j = Web3j.build(httpService);
    Credentials deployer = Credentials.create(DEPLOYER_KEY);
    usdcAddress = deployContract(deployer, bytecodeOf("MockUSDC"));
    routerAddress = deployContract(deployer, bytecodeOf("PaymentRouter"));
    mintTo(Credentials.create(PAYER_KEY).getAddress(), BigInteger.valueOf(1_000_000_000L));

    dataSource = new PGSimpleDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
  }

  @Test
  void indexesPaymentEventsSurvivesRestartAndRecoversFromAnvilReorg() throws Exception {
    approveAndPay(reference("01"));
    approveAndPay(reference("02"));
    mineEmptyBlock();

    SafeChainEventIndexer indexer = indexer();
    List<IndexingRunResult> firstScan = scanUntilIdle(indexer);
    assertEquals(2, firstScan.stream().mapToInt(IndexingRunResult::newEvents).sum());
    assertEquals(2, canonicalEventCount());

    // Simulated restart: freshly constructed stores and indexer must resume from the cursor.
    SafeChainEventIndexer restarted = indexer();
    IndexingRunResult resumed = restarted.indexNext(CHAIN_ID, latestBlockNumber());
    assertTrue(resumed.scannedRange().isEmpty(), "A restarted indexer must not rescan old blocks");
    assertEquals(2, canonicalEventCount());

    BigInteger headBeforeFork = latestBlockNumber();
    String snapshotId = evmSnapshot();
    String reorgedTxHash = approveAndPay(reference("03"));
    mineEmptyBlock();
    List<IndexingRunResult> thirdScan = scanUntilIdle(restarted);
    assertEquals(1, thirdScan.stream().mapToInt(IndexingRunResult::newEvents).sum());
    assertEquals(3, canonicalEventCount());

    // evm_revert discards the forked blocks; new blocks then break parent-hash continuity.
    // Five blocks let the confirmation buffer (1) reach past the fork so detection engages.
    evmRevert(snapshotId);
    for (int index = 0; index < 5; index++) {
      mineEmptyBlock();
    }
    List<IndexingRunResult> reorgDetection = scanUntilIdle(restarted);
    ReorgResolution reorg =
        reorgDetection.stream()
            .map(IndexingRunResult::reorg)
            .filter(java.util.Optional::isPresent)
            .map(java.util.Optional::get)
            .findFirst()
            .orElseThrow(() -> new AssertionError("The rebuilt chain must trigger a reorg resolution"));
    assertEquals(headBeforeFork, reorg.commonAncestor().number());
    // Only forked blocks below the safe head were indexed, so orphan evidence covers those two.
    assertEquals(2, reorg.orphanedBlocks().size());

    List<IndexingRunResult> rescan = scanUntilIdle(restarted);
    assertEquals(0, rescan.stream().mapToInt(IndexingRunResult::newEvents).sum());

    List<IndexedChainEvent> allEvents = eventsStore().findByChainId(CHAIN_ID);
    assertEquals(3, allEvents.size());
    IndexedChainEvent reorgedEvent =
        allEvents.stream()
            .filter(event -> event.key().transactionHash().value().equals(reorgedTxHash.toLowerCase()))
            .findFirst()
            .orElseThrow();
    assertFalse(reorgedEvent.canonical(), "The reverted payment event must stay visible but orphaned");
    assertEquals(2, canonicalEventCount());
    BigInteger safeHead = latestBlockNumber().subtract(BigInteger.ONE);
    assertEquals(blockHashAt(safeHead), blocksStore().findCanonicalByNumber(CHAIN_ID, safeHead).orElseThrow().hash());
  }

  private static SafeChainEventIndexer indexer() {
    ChainEventStore events = eventsStore();
    JdbcCanonicalBlockStore blocks = blocksStore();
    Web3jBlockHeaderSource headers = new Web3jBlockHeaderSource(web3j);
    return new SafeChainEventIndexer(
        new SafeBlockRangePlanner(1, 200),
        cursorsStore(),
        headers,
        new Web3jChainLogSource(web3j),
        new PaymentRouterEventParser(routerAddress),
        events,
        new CanonicalBlockTracker(blocks, events, headers));
  }

  private static JdbcChainEventStore eventsStore() {
    return new JdbcChainEventStore(dataSource);
  }

  private static JdbcCanonicalBlockStore blocksStore() {
    return new JdbcCanonicalBlockStore(dataSource);
  }

  private static BlockCursorStore cursorsStore() {
    return new JdbcBlockCursorStore(dataSource);
  }

  private static List<IndexingRunResult> scanUntilIdle(SafeChainEventIndexer indexer) throws IOException {
    List<IndexingRunResult> results = new ArrayList<>();
    IndexingRunResult result;
    do {
      result = indexer.indexNext(CHAIN_ID, latestBlockNumber());
      results.add(result);
    } while (result.scannedRange().isPresent() && result.reorg().isEmpty());
    return results;
  }

  private static long canonicalEventCount() {
    return eventsStore().findByChainId(CHAIN_ID).stream().filter(IndexedChainEvent::canonical).count();
  }

  private static BigInteger latestBlockNumber() throws IOException {
    return web3j.ethBlockNumber().send().getBlockNumber();
  }

  private static String blockHashAt(BigInteger number) throws IOException {
    EthBlock.Block block =
        web3j.ethGetBlockByNumber(DefaultBlockParameter.valueOf(number), false).send().getBlock();
    return block.getHash().toLowerCase();
  }

  private static String approveAndPay(String paymentReference) throws Exception {
    Credentials payer = Credentials.create(PAYER_KEY);
    call(payer, usdcAddress, encodeApprove());
    return call(payer, routerAddress, encodePay(paymentReference));
  }

  private static String encodeApprove() {
    return FunctionEncoder.encode(
        new Function(
            "approve",
            List.of(new Address(routerAddress.canonical()), new Uint256(PAYMENT_AMOUNT)),
            List.of(TypeReference.create(org.web3j.abi.datatypes.Bool.class))));
  }

  private static String encodePay(String paymentReference) {
    return FunctionEncoder.encode(
        new Function(
            "pay",
            List.of(
                new Address(usdcAddress.canonical()),
                new Address(RECIPIENT),
                new Uint256(PAYMENT_AMOUNT),
                new Bytes32(Numeric.hexStringToByteArray(paymentReference))),
            List.of()));
  }

  private static String reference(String suffix) {
    return "0x" + "00".repeat(30) + "be" + suffix;
  }

  private static String call(Credentials signer, EvmAddress target, String data) throws Exception {
    BigInteger nonce =
        web3j
            .ethGetTransactionCount(signer.getAddress(), DefaultBlockParameterName.PENDING)
            .send()
            .getTransactionCount();
    BigInteger gasPrice = ((EthGasPrice) web3j.ethGasPrice().send()).getGasPrice();
    RawTransaction transaction =
        RawTransaction.createTransaction(nonce, gasPrice, BigInteger.valueOf(500_000), target.canonical(), BigInteger.ZERO, data);
    byte[] signed = TransactionEncoder.signMessage(transaction, 31_337L, signer);
    EthSendTransaction response = web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send();
    assertTrue(response.getTransactionHash() != null, "Transaction submission must return a hash");
    TransactionReceipt receipt = waitForReceipt(response.getTransactionHash());
    assertEquals("0x1", receipt.getStatus(), "Indexed scenario transactions must succeed");
    return receipt.getTransactionHash();
  }

  private static void mineEmptyBlock() throws IOException {
    new Request<>("evm_mine", List.of(), httpService, MineResponse.class).send();
  }

  private static String evmSnapshot() throws IOException {
    SnapshotResponse response =
        new Request<>("evm_snapshot", List.of(), httpService, SnapshotResponse.class).send();
    return response.getResult();
  }

  private static void evmRevert(String snapshotId) throws IOException {
    BooleanResponse response =
        new Request<>("evm_revert", List.of(snapshotId), httpService, BooleanResponse.class).send();
    assertTrue(response.success(), "evm_revert must accept the snapshot id");
  }

  private static TransactionReceipt waitForReceipt(String transactionHash) throws Exception {
    long deadline = System.currentTimeMillis() + 30_000;
    while (System.currentTimeMillis() < deadline) {
      var receipt = web3j.ethGetTransactionReceipt(transactionHash).send().getTransactionReceipt();
      if (receipt.isPresent()) {
        return receipt.get();
      }
      Thread.sleep(200);
    }
    throw new IllegalStateException("Receipt for " + transactionHash + " was not mined in time");
  }

  private static EvmAddress deployContract(Credentials deployer, String bytecode) throws Exception {
    BigInteger nonce =
        web3j
            .ethGetTransactionCount(deployer.getAddress(), DefaultBlockParameterName.PENDING)
            .send()
            .getTransactionCount();
    BigInteger gasPrice = ((EthGasPrice) web3j.ethGasPrice().send()).getGasPrice();
    RawTransaction creation =
        RawTransaction.createContractTransaction(nonce, gasPrice, BigInteger.valueOf(3_000_000), BigInteger.ZERO, bytecode);
    byte[] signed = TransactionEncoder.signMessage(creation, 31_337L, deployer);
    EthSendTransaction response = web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send();
    TransactionReceipt receipt = waitForReceipt(response.getTransactionHash());
    return EvmAddress.parse(receipt.getContractAddress());
  }

  private static void mintTo(String account, BigInteger amount) throws Exception {
    String data =
        FunctionEncoder.encode(
            new Function(
                "mint",
                List.of(new Address(account), new Uint256(amount)),
                List.of(TypeReference.create(Uint256.class))));
    call(Credentials.create(DEPLOYER_KEY), usdcAddress, data);
  }

  private static String anvilRpcUrl() {
    return "http://" + ANVIL.getHost() + ":" + ANVIL.getMappedPort(8545);
  }

  private static String bytecodeOf(String contractName) throws IOException {
    Path artifact =
        Path.of("..", "..", "contracts", "out", contractName + ".sol", contractName + ".json");
    if (!Files.exists(artifact)) {
      throw new IllegalStateException(
          "Foundry artifact missing: " + artifact.toAbsolutePath() + ". Run `forge build` in contracts/ first.");
    }
    JsonNode node = new ObjectMapper().readTree(artifact.toFile());
    String object = node.path("bytecode").path("object").asText();
    assertTrue(object.startsWith("0x") && object.length() > 10, contractName + " bytecode must be present");
    return object;
  }

  private static final class MineResponse extends Response<String> {}

  private static final class SnapshotResponse extends Response<String> {}
}
