package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.agent.action.JdbcSafeActionStore;
import io.sentinelpay.agent.action.SafeActionPolicy;
import io.sentinelpay.agent.action.SafeActionPolicyProvider;
import io.sentinelpay.agent.action.SafeActionStatus;
import io.sentinelpay.agent.action.SafeErc20ActionService;
import io.sentinelpay.agent.action.SafeErc20TransferDraft;
import io.sentinelpay.agent.action.WithdrawalSafeActionAdapter;
import io.sentinelpay.chain.indexer.BlockCursorStore;
import io.sentinelpay.chain.indexer.CanonicalBlockTracker;
import io.sentinelpay.chain.indexer.ChainEventStore;
import io.sentinelpay.chain.indexer.Erc20TransferEventParser;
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
import io.sentinelpay.chain.config.ChainConfiguration;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.gateway.Web3jChainGateway;
import io.sentinelpay.chain.transaction.JdbcTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionAttemptStatus;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.Deposit;
import io.sentinelpay.funds.DepositAddress;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.funds.DepositStatus;
import io.sentinelpay.funds.Erc20DepositRangeProcessor;
import io.sentinelpay.funds.JdbcAssetRegistry;
import io.sentinelpay.funds.JdbcDepositAddressRegistry;
import io.sentinelpay.funds.JdbcFundsStore;
import io.sentinelpay.funds.JdbcWithdrawalStore;
import io.sentinelpay.funds.OutboxFundsEventRecorder;
import io.sentinelpay.funds.WithdrawalPolicy;
import io.sentinelpay.funds.WithdrawalService;
import io.sentinelpay.funds.WithdrawalSettledObserver;
import io.sentinelpay.funds.WithdrawalStatus;
import io.sentinelpay.payment.JdbcOutboxStore;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.reconciliation.JdbcReconciliationCaseStore;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneOffset;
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
import org.web3j.abi.FunctionReturnDecoder;
import org.web3j.abi.TypeReference;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.Request;
import org.web3j.protocol.core.Response;
import org.web3j.protocol.core.methods.response.BooleanResponse;
import org.web3j.protocol.core.methods.response.EthGasPrice;
import org.web3j.protocol.core.methods.response.EthCall;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Numeric;

/** Two real ERC20 fixtures share one index/deposit/ledger path; reorg appends a reversal. */
@Testcontainers(disabledWithoutDocker = true)
class AnvilErc20DepositIntegrationTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final MerchantId MERCHANT = new MerchantId("anvil-deposit-merchant");
  private static final EvmAddress RECIPIENT =
      EvmAddress.parse("0x3333333333333333333333333333333333333333");
  private static final BigInteger USDC_AMOUNT = BigInteger.valueOf(1_250_000);
  private static final BigInteger DAI_AMOUNT = new BigInteger("2500000000000000000");
  private static final String DEPLOYER_KEY =
      "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
  private static final String TREASURY_KEY =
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

  private static HttpService httpService;
  private static Web3j web3j;
  private static PGSimpleDataSource dataSource;
  private static EvmAddress usdc;
  private static EvmAddress dai;
  private static EvmAddress router;

  @BeforeAll
  static void setUpInfrastructure() throws Exception {
    httpService = new HttpService(anvilRpcUrl());
    web3j = Web3j.build(httpService);
    Credentials deployer = Credentials.create(DEPLOYER_KEY);
    usdc = deployContract(deployer, "MockUSDC");
    dai = deployContract(deployer, "MockDAI");
    router = deployContract(deployer, "PaymentRouter");
    mint(deployer, usdc, USDC_AMOUNT.multiply(BigInteger.TEN));
    mint(deployer, dai, DAI_AMOUNT.multiply(BigInteger.TEN));

    dataSource = new PGSimpleDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
  }

  @Test
  void twoTokensCreditThroughOnePipelineAndForkedDepositIsReversed() throws Exception {
    JdbcTransactionManager transactions = new JdbcTransactionManager(dataSource);
    JdbcAssetRegistry assets = new JdbcAssetRegistry(transactions);
    JdbcDepositAddressRegistry addresses = new JdbcDepositAddressRegistry(transactions);
    JdbcFundsStore funds = new JdbcFundsStore(transactions);
    Asset usdcAsset = Asset.enabled(CHAIN_ID, usdc, 6, "mUSDC");
    Asset daiAsset = Asset.enabled(CHAIN_ID, dai, 18, "mDAI");
    assets.register(usdcAsset);
    assets.register(daiAsset);
    addresses.register(DepositAddress.active(MERCHANT, "wallet-anvil", CHAIN_ID, RECIPIENT));
    DepositService deposits =
        new DepositService(
            assets,
            addresses,
            funds,
            new OutboxFundsEventRecorder(new JdbcOutboxStore(transactions)),
            transactions,
            Clock.fixed(Instant.parse("2026-08-11T03:00:00Z"), ZoneOffset.UTC));
    SafeChainEventIndexer indexer = indexer(assets, addresses, deposits);
    Credentials deployer = Credentials.create(DEPLOYER_KEY);

    transfer(deployer, usdc, USDC_AMOUNT);
    mineEmptyBlock();
    scanUntilIdle(indexer);
    assertEquals(1, deposits.creditFinalized(CHAIN_ID, latestBlockNumber(), 2));
    assertEquals(USDC_AMOUNT.toString(), funds.balance(MERCHANT, usdcAsset.id()).available().value());

    String snapshot = evmSnapshot();
    transfer(deployer, dai, DAI_AMOUNT);
    mineEmptyBlock();
    scanUntilIdle(indexer);
    assertEquals(1, deposits.creditFinalized(CHAIN_ID, latestBlockNumber(), 2));
    Deposit daiDeposit =
        funds.findDepositsByMerchant(MERCHANT).stream()
            .filter(deposit -> deposit.assetId().equals(daiAsset.id()))
            .findFirst()
            .orElseThrow();
    assertEquals(DepositStatus.CREDITED, daiDeposit.status());
    assertEquals(DAI_AMOUNT.toString(), funds.balance(MERCHANT, daiAsset.id()).available().value());

    evmRevert(snapshot);
    for (int index = 0; index < 5; index++) {
      mineEmptyBlock();
    }
    ReorgResolution reorg =
        scanUntilIdle(indexer).stream()
            .map(IndexingRunResult::reorg)
            .filter(java.util.Optional::isPresent)
            .map(java.util.Optional::get)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Replacement branch must trigger reorg"));
    assertEquals(1, deposits.handleReorg(reorg));

    Deposit reversed = funds.findDeposit(daiDeposit.id()).orElseThrow();
    assertEquals(DepositStatus.REVERSED, reversed.status());
    assertTrue(reversed.reversalJournalId() != null);
    assertEquals("0", funds.balance(MERCHANT, daiAsset.id()).available().value());
    assertEquals(USDC_AMOUNT.toString(), funds.balance(MERCHANT, usdcAsset.id()).available().value());
    assertEquals(3, funds.findJournalsByMerchant(MERCHANT).size());
    assertFalse(
        eventsStore().findByChainId(CHAIN_ID).stream()
            .filter(event -> event.key().equals(daiDeposit.eventKey()))
            .findFirst()
            .orElseThrow()
            .canonical());
  }

  @Test
  void creditedDepositFreezesTransfersSettlesAndRestoresFrozenAfterRealFork()
      throws Exception {
    MerchantId merchant = new MerchantId("anvil-withdrawal-merchant");
    Credentials deployer = Credentials.create(DEPLOYER_KEY);
    Credentials treasury = Credentials.create(TREASURY_KEY);
    EvmAddress treasuryAddress = EvmAddress.parse(treasury.getAddress());
    EvmAddress destination =
        EvmAddress.parse("0x5555555555555555555555555555555555555555");
    BigInteger depositAmount = BigInteger.valueOf(800_000);
    BigInteger withdrawalAmount = BigInteger.valueOf(300_000);

    JdbcTransactionManager transactions = new JdbcTransactionManager(dataSource);
    JdbcAssetRegistry assets = new JdbcAssetRegistry(transactions);
    JdbcDepositAddressRegistry addresses = new JdbcDepositAddressRegistry(transactions);
    JdbcFundsStore funds = new JdbcFundsStore(transactions);
    JdbcWithdrawalStore withdrawalStore = new JdbcWithdrawalStore(transactions);
    Asset usdcAsset = Asset.enabled(CHAIN_ID, usdc, 6, "mUSDC");
    assets.register(usdcAsset);
    addresses.register(
        DepositAddress.active(merchant, "treasury-anvil", CHAIN_ID, treasuryAddress));
    DepositService deposits =
        new DepositService(
            assets,
            addresses,
            funds,
            new OutboxFundsEventRecorder(new JdbcOutboxStore(transactions)),
            transactions,
            Clock.systemUTC());
    SafeChainEventIndexer indexer = indexer(assets, addresses, deposits);

    transferTo(deployer, usdc, treasuryAddress, depositAmount);
    mineEmptyBlock();
    scanUntilIdle(indexer);
    assertEquals(1, deposits.creditFinalized(CHAIN_ID, latestBlockNumber(), 1));
    assertEquals(
        depositAmount.toString(), funds.balance(merchant, usdcAsset.id()).available().value());

    Web3jChainGateway gateway =
        new Web3jChainGateway(
            new ChainConfiguration(
                ChainProfile.LOCAL,
                URI.create(anvilRpcUrl()),
                null,
                CHAIN_ID,
                1,
                router,
                usdc,
                true),
            TREASURY_KEY,
            java.time.Duration.ofSeconds(5),
            java.time.Duration.ofSeconds(10),
            Clock.systemUTC());
    JdbcTransactionRuntimeStore runtime = new JdbcTransactionRuntimeStore(dataSource);
    WithdrawalService withdrawals =
        new WithdrawalService(
            assets,
            funds,
            withdrawalStore,
            new OutboxFundsEventRecorder(new JdbcOutboxStore(transactions)),
            new DefaultAuthorizationService(),
            runtime,
            gateway,
            treasuryAddress,
            new WithdrawalPolicy(BigInteger.valueOf(10_000_000)),
            TransactionFeePolicy.conservativeLocalTestnetDefaults(),
            new JdbcReconciliationCaseStore(transactions),
            transactions,
            WithdrawalSettledObserver.noop(),
            1,
            java.time.Duration.ofSeconds(30),
            Clock.systemUTC());
    String snapshot = evmSnapshot();

    Clock actionClock = Clock.systemUTC();
    SafeActionPolicy safePolicy =
        new SafeActionPolicy(
            "anvil-safe-v1",
            true,
            false,
            ChainProfile.LOCAL,
            java.util.Set.of(CHAIN_ID),
            java.util.Set.of(treasuryAddress),
            java.util.Set.of(usdc),
            java.util.Set.of(destination),
            BigInteger.valueOf(1_000_000),
            BigInteger.valueOf(2_000_000),
            BigInteger.valueOf(1_000_000),
            BigInteger.valueOf(5_000_000_000L),
            BigInteger.valueOf(200_000_000_000L),
            Duration.ofMinutes(5),
            Duration.ofSeconds(30));
    SafeErc20ActionService safeActions =
        new SafeErc20ActionService(
            new DefaultAuthorizationService(),
            new JdbcSafeActionStore(dataSource, new ObjectMapper()),
            SafeActionPolicyProvider.fixed(safePolicy),
            new WithdrawalSafeActionAdapter(withdrawals),
            actionClock);
    ActorPrincipal operator = merchantActor(merchant, ActorRole.OPS_OPERATOR);
    var pendingAction =
        safeActions.draft(
            operator,
            new IdempotencyKey("anvil-safe-action-key-00001"),
            new SafeErc20TransferDraft(
                merchant,
                CHAIN_ID,
                treasuryAddress,
                usdc,
                destination,
                AtomicAmount.of(withdrawalAmount)));
    assertEquals(SafeActionStatus.PENDING_APPROVAL, pendingAction.status());
    assertEquals(BigInteger.ZERO, erc20Balance(usdc, destination));
    safeActions.approve(
        merchantActor(merchant, ActorRole.APPROVER),
        merchant,
        pendingAction.id(),
        pendingAction.approvalPayloadHash());
    var executedAction = safeActions.execute(operator, merchant, pendingAction.id());
    assertEquals(SafeActionStatus.EXECUTED, executedAction.status());
    var withdrawal = withdrawalStore.find(executedAction.withdrawalId()).orElseThrow();
    assertEquals(WithdrawalStatus.CONFIRMING, withdrawal.status());
    mineEmptyBlock();
    scanUntilIdle(indexer);
    withdrawals.trackPending();

    var settled = withdrawalStore.find(withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.SETTLED, settled.status());
    assertEquals(withdrawalAmount, erc20Balance(usdc, destination));
    assertEquals(
        depositAmount.subtract(withdrawalAmount).toString(),
        funds.balance(merchant, usdcAsset.id()).available().value());
    assertEquals("0", funds.balance(merchant, usdcAsset.id()).frozen().value());
    assertEquals(
        TransactionAttemptStatus.FINALIZED,
        runtime.findLatestAttempt(settled.operationId()).orElseThrow().status());

    evmRevert(snapshot);
    for (int index = 0; index < 4; index++) {
      mineEmptyBlock();
    }
    ReorgResolution reorg =
        scanUntilIdle(indexer).stream()
            .map(IndexingRunResult::reorg)
            .filter(java.util.Optional::isPresent)
            .map(java.util.Optional::get)
            .findFirst()
            .orElseThrow(() -> new AssertionError("Withdrawal fork must trigger reorg"));
    assertEquals(1, withdrawals.handleReorg(reorg));

    var reconciled = withdrawalStore.find(withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.RECONCILIATION_REQUIRED, reconciled.status());
    assertTrue(reconciled.reorgJournalId() != null);
    assertTrue(reconciled.reconciliationCaseId() != null);
    assertEquals(withdrawalAmount.toString(), funds.balance(merchant, usdcAsset.id()).frozen().value());
    assertEquals(BigInteger.ZERO, erc20Balance(usdc, destination));
  }

  private static SafeChainEventIndexer indexer(
      JdbcAssetRegistry assets,
      JdbcDepositAddressRegistry addresses,
      DepositService deposits) {
    ChainEventStore events = eventsStore();
    Web3jBlockHeaderSource headers = new Web3jBlockHeaderSource(web3j);
    Web3jChainLogSource logs = new Web3jChainLogSource(web3j);
    Erc20DepositRangeProcessor processor =
        new Erc20DepositRangeProcessor(
            logs,
            events,
            new Erc20TransferEventParser(),
            assets,
            addresses,
            deposits);
    return new SafeChainEventIndexer(
        new SafeBlockRangePlanner(1, 200),
        cursorsStore(),
        headers,
        logs,
        new PaymentRouterEventParser(router),
        events,
        new CanonicalBlockTracker(blocksStore(), events, headers),
        List.of(processor));
  }

  private static List<IndexingRunResult> scanUntilIdle(SafeChainEventIndexer indexer)
      throws IOException {
    List<IndexingRunResult> results = new ArrayList<>();
    IndexingRunResult result;
    do {
      result = indexer.indexNext(CHAIN_ID, latestBlockNumber());
      results.add(result);
    } while (result.scannedRange().isPresent() && result.reorg().isEmpty());
    return results;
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

  private static void mint(Credentials owner, EvmAddress token, BigInteger amount)
      throws Exception {
    call(
        owner,
        token,
        FunctionEncoder.encode(
            new Function(
                "mint",
                List.of(new Address(owner.getAddress()), new Uint256(amount)),
                List.of())));
  }

  private static void transfer(Credentials owner, EvmAddress token, BigInteger amount)
      throws Exception {
    transferTo(owner, token, RECIPIENT, amount);
  }

  private static void transferTo(
      Credentials owner, EvmAddress token, EvmAddress recipient, BigInteger amount)
      throws Exception {
    call(
        owner,
        token,
        FunctionEncoder.encode(
            new Function(
                "transfer",
                List.of(new Address(recipient.canonical()), new Uint256(amount)),
                List.of(TypeReference.create(org.web3j.abi.datatypes.Bool.class)))));
  }

  private static BigInteger erc20Balance(EvmAddress token, EvmAddress owner) throws IOException {
    Function function =
        new Function(
            "balanceOf",
            List.of(new Address(owner.canonical())),
            List.of(TypeReference.create(Uint256.class)));
    EthCall response =
        web3j
            .ethCall(
                org.web3j.protocol.core.methods.request.Transaction.createEthCallTransaction(
                    null, token.canonical(), FunctionEncoder.encode(function)),
                DefaultBlockParameterName.LATEST)
            .send();
    return (BigInteger) FunctionReturnDecoder.decode(response.getValue(), function.getOutputParameters())
        .getFirst()
        .getValue();
  }

  private static ActorPrincipal merchantActor(MerchantId merchant, ActorRole role) {
    return new ActorPrincipal(
        role == ActorRole.MERCHANT_API ? "anvil-merchant-api" : "anvil-ops-operator",
        role == ActorRole.MERCHANT_API ? ActorType.SERVICE_ACCOUNT : ActorType.HUMAN_OPERATOR,
        java.util.Set.of(role),
        java.util.Set.of(merchant.value()),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }

  private static String call(Credentials signer, EvmAddress target, String data) throws Exception {
    BigInteger nonce =
        web3j
            .ethGetTransactionCount(signer.getAddress(), DefaultBlockParameterName.PENDING)
            .send()
            .getTransactionCount();
    BigInteger gasPrice = ((EthGasPrice) web3j.ethGasPrice().send()).getGasPrice();
    RawTransaction transaction =
        RawTransaction.createTransaction(
            nonce, gasPrice, BigInteger.valueOf(500_000), target.canonical(), BigInteger.ZERO, data);
    byte[] signed = TransactionEncoder.signMessage(transaction, CHAIN_ID.value(), signer);
    EthSendTransaction response =
        web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send();
    assertTrue(response.getTransactionHash() != null, "Transaction must return a hash");
    TransactionReceipt receipt = waitForReceipt(response.getTransactionHash());
    assertEquals("0x1", receipt.getStatus());
    return response.getTransactionHash();
  }

  private static EvmAddress deployContract(Credentials deployer, String contractName)
      throws Exception {
    BigInteger nonce =
        web3j
            .ethGetTransactionCount(deployer.getAddress(), DefaultBlockParameterName.PENDING)
            .send()
            .getTransactionCount();
    BigInteger gasPrice = ((EthGasPrice) web3j.ethGasPrice().send()).getGasPrice();
    RawTransaction transaction =
        RawTransaction.createContractTransaction(
            nonce,
            gasPrice,
            BigInteger.valueOf(3_000_000),
            BigInteger.ZERO,
            bytecodeOf(contractName));
    byte[] signed = TransactionEncoder.signMessage(transaction, CHAIN_ID.value(), deployer);
    EthSendTransaction response =
        web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send();
    return EvmAddress.parse(waitForReceipt(response.getTransactionHash()).getContractAddress());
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
    throw new IllegalStateException("Receipt was not mined in time: " + transactionHash);
  }

  private static BigInteger latestBlockNumber() throws IOException {
    return web3j.ethBlockNumber().send().getBlockNumber();
  }

  private static void mineEmptyBlock() throws IOException {
    new Request<>("evm_mine", List.of(), httpService, MineResponse.class).send();
  }

  private static String evmSnapshot() throws IOException {
    return new Request<>("evm_snapshot", List.of(), httpService, SnapshotResponse.class)
        .send()
        .getResult();
  }

  private static void evmRevert(String snapshot) throws IOException {
    BooleanResponse response =
        new Request<>("evm_revert", List.of(snapshot), httpService, BooleanResponse.class).send();
    assertTrue(response.success());
  }

  private static String bytecodeOf(String contractName) throws IOException {
    Path artifact =
        Path.of("..", "..", "contracts", "out", contractName + ".sol", contractName + ".json");
    if (!Files.exists(artifact)) {
      throw new IllegalStateException("Foundry artifact missing: " + artifact.toAbsolutePath());
    }
    JsonNode node = new ObjectMapper().readTree(artifact.toFile());
    return node.path("bytecode").path("object").asText();
  }

  private static String anvilRpcUrl() {
    return "http://" + ANVIL.getHost() + ":" + ANVIL.getMappedPort(8545);
  }

  private static final class MineResponse extends Response<String> {}

  private static final class SnapshotResponse extends Response<String> {}
}
