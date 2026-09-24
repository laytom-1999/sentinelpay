package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.chain.config.ChainConfiguration;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.gateway.Web3jChainGateway;
import io.sentinelpay.chain.transaction.ChainTransactionStatus;
import io.sentinelpay.chain.transaction.InMemoryChainTransactionStore;
import io.sentinelpay.chain.transaction.InMemoryTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.JdbcChainTransactionStore;
import io.sentinelpay.chain.transaction.JdbcTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionAttemptStatus;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.CreatePaymentCommand;
import io.sentinelpay.payment.InMemoryPaymentIntentRepository;
import io.sentinelpay.payment.JdbcPaymentIntentRepository;
import io.sentinelpay.payment.OutboxRecorder;
import io.sentinelpay.payment.PaymentApplicationService;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.PaymentFinalizedObserver;
import io.sentinelpay.payment.PaymentSubmissionService;
import io.sentinelpay.payment.ReceiptTrackingWorker;
import io.sentinelpay.payment.TransactionRunner;
import io.sentinelpay.chain.indexer.PaymentRouterEventParser;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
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
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.RawTransaction;
import org.web3j.crypto.TransactionEncoder;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameterName;
import org.web3j.protocol.core.Request;
import org.web3j.protocol.core.methods.response.BooleanResponse;
import org.web3j.protocol.core.methods.response.EthGasPrice;
import org.web3j.protocol.core.methods.response.EthGetTransactionCount;
import org.web3j.protocol.core.methods.response.EthSendTransaction;
import org.web3j.protocol.core.methods.response.Log;
import org.web3j.protocol.core.methods.response.TransactionReceipt;
import org.web3j.protocol.http.HttpService;
import org.web3j.utils.Numeric;

/** Real Anvil lifecycle: approve + router pay, receipt, finality, failures, and JDBC evidence. */
@Testcontainers(disabledWithoutDocker = true)
class AnvilPaymentLifecycleIntegrationTest {
  private static final Instant BASE = Instant.parse("2026-08-05T00:00:00Z");
  // Foundry/Anvil publicly documented default accounts; valid only for this throw-away container.
  private static final String DEPLOYER_KEY =
      "0xac0974bec39a17e36ba4a6b4d238ff944bacb478cbed5efcae784d7bf4f2ff80";
  private static final String FUNDED_PAYER_KEY =
      "0x59c6995e998f97a5a0044966f0945389dc9e86dae88c7a8412f4603b6b78690d";
  private static final String BROKE_PAYER_KEY =
      "0x5de4111afa1a4b94908f83103eb1f1706367c2e68ca870fc3fb9a804cdab365a";
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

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
    mintTo(Credentials.create(FUNDED_PAYER_KEY).getAddress(), BigInteger.valueOf(1_000_000_000L));

    dataSource = new PGSimpleDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
  }

  @Test
  void approvesPaysConfirmsFinalizesAndEmitsTheRouterEvent() throws Exception {
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    InMemoryChainTransactionStore transactions = new InMemoryChainTransactionStore();
    PaymentIntent payment = createPayment(payments, "anvil-happy-path-key-0001");
    Web3jChainGateway gateway = gateway(FUNDED_PAYER_KEY, Duration.ofSeconds(30));

    submit(gateway, payments, transactions, payment, FUNDED_PAYER_KEY);
    assertEquals(PaymentStatus.SUBMITTED, reload(payments, payment).status());

    track(gateway, payments, transactions, payment);
    PaymentIntent finalized = reload(payments, payment);
    assertEquals(PaymentStatus.FINALIZED, finalized.status());
    assertEquals(
        ChainTransactionStatus.CONFIRMED,
        transactions.findByPaymentId(payment.id()).orElseThrow().status());

    List<Log> logs = routerLogs();
    assertTrue(logs.size() >= 1, "Expected at least one PaymentExecuted event");
    String topic = new PaymentRouterEventParser(routerAddress).paymentExecutedTopic();
    assertTrue(logs.stream().anyMatch(log -> topic.equals(log.getTopics().get(0))));
  }

  @Test
  void revertedPaymentNeverFinalizes() throws Exception {
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    InMemoryChainTransactionStore transactions = new InMemoryChainTransactionStore();
    PaymentIntent payment = createPayment(payments, "anvil-revert-path-key-0001");
    Web3jChainGateway gateway = gateway(BROKE_PAYER_KEY, Duration.ofSeconds(30));

    submit(gateway, payments, transactions, payment, BROKE_PAYER_KEY);
    track(gateway, payments, transactions, payment);

    assertEquals(PaymentStatus.EXPIRED, reload(payments, payment).status());
    assertEquals(
        ChainTransactionStatus.REVERTED,
        transactions.findByPaymentId(payment.id()).orElseThrow().status());
  }

  @Test
  void unreachableRpcFailsSubmissionWithoutMarkingSuccess() {
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    InMemoryChainTransactionStore transactions = new InMemoryChainTransactionStore();
    PaymentIntent payment = createPayment(payments, "anvil-badrpc-path-key-0001");
    Web3jChainGateway broken =
        new Web3jChainGateway(
            configuration("http://127.0.0.1:59999"),
            FUNDED_PAYER_KEY,
            Duration.ofSeconds(2),
            Duration.ofSeconds(2),
            Duration.ofSeconds(2),
            Clock.systemUTC());

    ChainGatewayException failure =
        assertThrows(
            ChainGatewayException.class,
            () ->
                broken.pendingNonce(
                    payment.chainId(),
                    EvmAddress.parse(Credentials.create(FUNDED_PAYER_KEY).getAddress())));
    assertNotNull(failure.code());

    submit(broken, payments, transactions, payment, FUNDED_PAYER_KEY);
    assertEquals(PaymentStatus.SUBMISSION_FAILED, reload(payments, payment).status());
  }

  @Test
  void failedPrimaryRpcFallsBackToSecondaryForReadsAndTheExactSignedWrite() {
    Credentials signer = Credentials.create(FUNDED_PAYER_KEY);
    ChainConfiguration failoverConfiguration =
        new ChainConfiguration(
            ChainProfile.LOCAL,
            URI.create("http://127.0.0.1:59999"),
            URI.create(anvilRpcUrl()),
            new ChainId(31_337),
            1,
            routerAddress,
            usdcAddress,
            true);
    Web3jChainGateway failover =
        new Web3jChainGateway(
            failoverConfiguration,
            FUNDED_PAYER_KEY,
            Duration.ofSeconds(1),
            Duration.ofSeconds(5),
            Clock.systemUTC());
    EvmAddress signerAddress = EvmAddress.parse(signer.getAddress());
    BigInteger nonce = failover.pendingNonce(new ChainId(31_337), signerAddress);
    var prepared =
        failover.prepare(
            new TransactionCall(
                new ChainId(31_337),
                signerAddress,
                EvmAddress.parse(Credentials.create(BROKE_PAYER_KEY).getAddress()),
                BigInteger.ZERO,
                "0x"),
            nonce,
            TransactionFeePolicy.conservativeLocalTestnetDefaults());
    var signed = failover.sign(prepared);

    var broadcast = failover.broadcast(signed);

    assertEquals(signed.transactionHash(), broadcast.transactionHash());
    URI secondary = URI.create(anvilRpcUrl());
    assertEquals(secondary.getHost() + ":" + secondary.getPort(), broadcast.providerHost());
  }

  @Test
  void approvalReceiptTimeoutIsClassifiedAndDoesNotMarkSuccess() throws Exception {
    setAutomine(false);
    try {
      InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
      InMemoryChainTransactionStore transactions = new InMemoryChainTransactionStore();
      PaymentIntent payment = createPayment(payments, "anvil-timeout-path-key-0001");
      Web3jChainGateway slowReceipt = gateway(FUNDED_PAYER_KEY, Duration.ofSeconds(2));

      submit(
          slowReceipt,
          payments,
          transactions,
          payment,
          FUNDED_PAYER_KEY,
          Duration.ofSeconds(2));
      assertEquals(PaymentStatus.BROADCAST_UNKNOWN, reload(payments, payment).status());
    } finally {
      setAutomine(true);
    }
  }

  @Test
  void persistsChainTransactionEvidenceInPostgres() throws Exception {
    PaymentIntentRepository payments = new JdbcPaymentIntentRepository(dataSource);
    JdbcChainTransactionStore transactions = new JdbcChainTransactionStore(dataSource);
    PaymentApplicationService service =
        new PaymentApplicationService(
            payments, new DefaultAuthorizationService(), Clock.fixed(BASE, ZoneOffset.UTC));
    PaymentIntent payment =
        service
            .create(
                MERCHANT,
                new CreatePaymentCommand(
                    new MerchantId("demo-merchant"),
                    new IdempotencyKey("anvil-jdbc-path-key-0000001"),
                    new ChainId(31_337),
                    new Token(usdcAddress, 6),
                    new AtomicAmount("12500000"),
                    EvmAddress.parse(Credentials.create(BROKE_PAYER_KEY).getAddress())))
            .payment();
    Web3jChainGateway gateway = gateway(FUNDED_PAYER_KEY, Duration.ofSeconds(30));
    JdbcTransactionRuntimeStore runtime = new JdbcTransactionRuntimeStore(dataSource);

    submit(gateway, payments, transactions, payment, FUNDED_PAYER_KEY, runtime);
    track(gateway, payments, transactions, payment, runtime);

    var stored = transactions.findByPaymentId(payment.id()).orElseThrow();
    assertEquals(ChainTransactionStatus.CONFIRMED, stored.status());
    assertNotNull(stored.blockHash());
    assertNotNull(stored.blockNumber());
    assertEquals("demo-merchant", stored.merchantId().value());
    var operations = runtime.findOperations("PAYMENT", payment.id().value());
    assertEquals(2, operations.size());
    assertTrue(operations.stream().allMatch(operation -> runtime.findAttempts(operation.id()).size() == 1));
    assertEquals(
        TransactionAttemptStatus.FINALIZED,
        operations.stream()
            .filter(operation -> operation.type() == TransactionOperationType.PAYMENT_ROUTER_CALL)
            .findFirst()
            .flatMap(operation -> runtime.findLatestAttempt(operation.id()))
            .orElseThrow()
            .status());
  }

  private static void submit(
      Web3jChainGateway gateway,
      PaymentIntentRepository payments,
      io.sentinelpay.chain.transaction.ChainTransactionStore transactions,
      PaymentIntent payment,
      String signerKey) {
    submit(
        gateway,
        payments,
        transactions,
        payment,
        signerKey,
        Duration.ofSeconds(30),
        new InMemoryTransactionRuntimeStore());
  }

  private static void submit(
      Web3jChainGateway gateway,
      PaymentIntentRepository payments,
      io.sentinelpay.chain.transaction.ChainTransactionStore transactions,
      PaymentIntent payment,
      String signerKey,
      TransactionRuntimeStore runtimeStore) {
    submit(
        gateway,
        payments,
        transactions,
        payment,
        signerKey,
        Duration.ofSeconds(30),
        runtimeStore);
  }

  private static void submit(
      Web3jChainGateway gateway,
      PaymentIntentRepository payments,
      io.sentinelpay.chain.transaction.ChainTransactionStore transactions,
      PaymentIntent payment,
      String signerKey,
      Duration approvalReceiptTimeout) {
    submit(
        gateway,
        payments,
        transactions,
        payment,
        signerKey,
        approvalReceiptTimeout,
        new InMemoryTransactionRuntimeStore());
  }

  private static void submit(
      Web3jChainGateway gateway,
      PaymentIntentRepository payments,
      io.sentinelpay.chain.transaction.ChainTransactionStore transactions,
      PaymentIntent payment,
      String signerKey,
      Duration approvalReceiptTimeout,
      TransactionRuntimeStore runtimeStore) {
    new PaymentSubmissionService(
            payments,
            new DefaultAuthorizationService(),
            transactions,
            runtimeStore,
            gateway,
            routerAddress,
            EvmAddress.parse(Credentials.create(signerKey).getAddress()),
            OutboxRecorder.noop(),
            TransactionRunner.direct(),
            TransactionFeePolicy.conservativeLocalTestnetDefaults(),
            approvalReceiptTimeout,
            Clock.fixed(BASE, ZoneOffset.UTC))
        .submit(MERCHANT, payment.merchantId(), payment.id());
  }

  private static void track(
      Web3jChainGateway gateway,
      PaymentIntentRepository payments,
      io.sentinelpay.chain.transaction.ChainTransactionStore transactions,
      PaymentIntent payment) {
    new ReceiptTrackingWorker(
            payments,
            new DefaultAuthorizationService(),
            transactions,
            gateway,
            1,
            Duration.ofSeconds(30),
            OutboxRecorder.noop(),
            Clock.fixed(BASE.plusSeconds(60), ZoneOffset.UTC))
        .track(MERCHANT, payment.merchantId(), payment.id());
  }

  private static void track(
      Web3jChainGateway gateway,
      PaymentIntentRepository payments,
      io.sentinelpay.chain.transaction.ChainTransactionStore transactions,
      PaymentIntent payment,
      TransactionRuntimeStore runtimeStore) {
    new ReceiptTrackingWorker(
            payments,
            new DefaultAuthorizationService(),
            transactions,
            gateway,
            1,
            Duration.ofSeconds(30),
            OutboxRecorder.noop(),
            PaymentFinalizedObserver.noop(),
            TransactionRunner.direct(),
            runtimeStore,
            Clock.fixed(BASE.plusSeconds(60), ZoneOffset.UTC))
        .track(MERCHANT, payment.merchantId(), payment.id());
  }

  private static Web3jChainGateway gateway(String privateKey, Duration approvalTimeout) {
    return new Web3jChainGateway(
        configuration(anvilRpcUrl()),
        privateKey,
        Duration.ofSeconds(5),
        Duration.ofSeconds(10),
        approvalTimeout,
        Clock.systemUTC());
  }

  private static PaymentIntent createPayment(PaymentIntentRepository payments, String idempotencyKey) {
    PaymentApplicationService service =
        new PaymentApplicationService(
            payments, new DefaultAuthorizationService(), Clock.fixed(BASE, ZoneOffset.UTC));
    return service
        .create(
            MERCHANT,
            new CreatePaymentCommand(
                new MerchantId("demo-merchant"),
                new IdempotencyKey(idempotencyKey),
                new ChainId(31_337),
                new Token(usdcAddress, 6),
                new AtomicAmount("12500000"),
                EvmAddress.parse(Credentials.create(BROKE_PAYER_KEY).getAddress())))
        .payment();
  }

  private static PaymentIntent reload(PaymentIntentRepository payments, PaymentIntent payment) {
    return payments.findByMerchantIdAndId("demo-merchant", payment.id().value()).orElseThrow();
  }

  private static List<Log> routerLogs() throws IOException {
    org.web3j.protocol.core.methods.request.EthFilter filter =
        new org.web3j.protocol.core.methods.request.EthFilter(
                DefaultBlockParameterName.EARLIEST,
                DefaultBlockParameterName.LATEST,
                routerAddress.canonical())
            .addSingleTopic(new PaymentRouterEventParser(routerAddress).paymentExecutedTopic());
    return web3j.ethGetLogs(filter).send().getLogs().stream()
        .map(result -> (Log) result.get())
        .toList();
  }

  private static void setAutomine(boolean enabled) throws IOException {
    Request<?, BooleanResponse> request =
        new Request<>("evm_setAutomine", List.of(enabled), httpService, BooleanResponse.class);
    request.send();
  }

  private static String anvilRpcUrl() {
    return "http://" + ANVIL.getHost() + ":" + ANVIL.getMappedPort(8545);
  }

  private static ChainConfiguration configuration(String rpcUrl) {
    return new ChainConfiguration(
        ChainProfile.LOCAL,
        URI.create(rpcUrl),
        new ChainId(31_337),
        1,
        routerAddress == null
            ? EvmAddress.parse("0x0000000000000000000000000000000000000001")
            : routerAddress,
        usdcAddress == null
            ? EvmAddress.parse("0x0000000000000000000000000000000000000001")
            : usdcAddress,
        true);
  }

  private static EvmAddress deployContract(Credentials deployer, String bytecode) throws Exception {
    BigInteger nonce = pendingNonce(deployer.getAddress());
    BigInteger gasPrice = ((EthGasPrice) web3j.ethGasPrice().send()).getGasPrice();
    RawTransaction creation =
        RawTransaction.createContractTransaction(nonce, gasPrice, BigInteger.valueOf(3_000_000), BigInteger.ZERO, bytecode);
    EthSendTransaction response = sendSigned(deployer, creation);
    TransactionReceipt receipt = waitForReceipt(response.getTransactionHash());
    return EvmAddress.parse(receipt.getContractAddress());
  }

  private static void mintTo(String account, BigInteger amount) throws Exception {
    Credentials deployer = Credentials.create(DEPLOYER_KEY);
    BigInteger nonce = pendingNonce(deployer.getAddress());
    BigInteger gasPrice = ((EthGasPrice) web3j.ethGasPrice().send()).getGasPrice();
    String data =
        FunctionEncoder.encode(
            new Function(
                "mint",
                List.of(new Address(account), new Uint256(amount)),
                List.of(TypeReference.create(Uint256.class))));
    RawTransaction mint =
        RawTransaction.createTransaction(nonce, gasPrice, BigInteger.valueOf(200_000), usdcAddress.canonical(), BigInteger.ZERO, data);
    EthSendTransaction response = sendSigned(deployer, mint);
    TransactionReceipt receipt = waitForReceipt(response.getTransactionHash());
    assertTrue("0x1".equals(receipt.getStatus()), "Mint must succeed");
  }

  private static EthSendTransaction sendSigned(Credentials credentials, RawTransaction transaction)
      throws IOException {
    byte[] signed = TransactionEncoder.signMessage(transaction, 31_337L, credentials);
    return web3j.ethSendRawTransaction(Numeric.toHexString(signed)).send();
  }

  private static BigInteger pendingNonce(String address) throws IOException {
    EthGetTransactionCount count =
        web3j.ethGetTransactionCount(address, DefaultBlockParameterName.PENDING).send();
    return count.getTransactionCount();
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
}
