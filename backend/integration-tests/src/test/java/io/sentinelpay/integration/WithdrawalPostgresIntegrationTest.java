package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import io.sentinelpay.chain.gateway.DisabledChainGateway;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.transaction.InMemoryTransactionRuntimeStore;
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
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.CreateWithdrawalCommand;
import io.sentinelpay.funds.InsufficientAvailableBalanceException;
import io.sentinelpay.funds.JdbcAssetRegistry;
import io.sentinelpay.funds.JdbcFundsStore;
import io.sentinelpay.funds.JdbcWithdrawalStore;
import io.sentinelpay.funds.LedgerAccountType;
import io.sentinelpay.funds.LedgerDirection;
import io.sentinelpay.funds.LedgerEntry;
import io.sentinelpay.funds.LedgerJournal;
import io.sentinelpay.funds.LedgerJournalType;
import io.sentinelpay.funds.OutboxFundsEventRecorder;
import io.sentinelpay.funds.WithdrawalPolicy;
import io.sentinelpay.funds.WithdrawalService;
import io.sentinelpay.funds.WithdrawalSettledObserver;
import io.sentinelpay.funds.WithdrawalStatus;
import io.sentinelpay.payment.JdbcOutboxStore;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.reconciliation.JdbcReconciliationCaseStore;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class WithdrawalPostgresIntegrationTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress TOKEN = address("71");
  private static final EvmAddress SIGNER = address("72");
  private static final EvmAddress DESTINATION = address("73");
  private static final Instant NOW = Instant.parse("2026-08-11T03:00:00Z");

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  private static PGSimpleDataSource dataSource;
  private static Asset asset;

  @BeforeAll
  static void migrate() {
    dataSource = new PGSimpleDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    JdbcTransactionManager transactions = new JdbcTransactionManager(dataSource);
    asset = Asset.enabled(CHAIN_ID, TOKEN, 6, "WITHDRAW-USDC");
    new JdbcAssetRegistry(transactions).register(asset);
  }

  @Test
  void twoServiceInstancesCannotOverdrawOneAvailableBalance() throws Exception {
    MerchantId merchant = new MerchantId("withdrawal-concurrency-merchant");
    seedAvailable(merchant, BigInteger.valueOf(1_000));
    WithdrawalService first = service(new JdbcTransactionManager(dataSource));
    WithdrawalService second = service(new JdbcTransactionManager(dataSource));

    try (var executor = Executors.newFixedThreadPool(2)) {
      List<Future<Object>> results =
          executor.invokeAll(
              List.of(
                  create(first, merchant, "withdrawal-concurrent-key-0001", "700"),
                  create(second, merchant, "withdrawal-concurrent-key-0002", "700")));
      List<Object> outcomes = List.of(outcome(results.get(0)), outcome(results.get(1)));
      assertEquals(1, outcomes.stream().filter(value -> value instanceof UUID).count());
      assertEquals(
          1,
          outcomes.stream()
              .filter(value -> value instanceof InsufficientAvailableBalanceException)
              .count());
    }

    JdbcTransactionManager verification = new JdbcTransactionManager(dataSource);
    JdbcFundsStore funds = new JdbcFundsStore(verification);
    JdbcWithdrawalStore withdrawals = new JdbcWithdrawalStore(verification);
    assertEquals(1, withdrawals.findByMerchant(merchant).size());
    assertEquals("300", funds.balance(merchant, asset.id()).available().value());
    assertEquals("700", funds.balance(merchant, asset.id()).frozen().value());
    assertEquals(2, funds.findJournalsByMerchant(merchant).size());
    assertEquals(3, countWithdrawalOutbox(merchant));
  }

  @Test
  void concurrentIdempotencyReplayCreatesOneFreezeAndOneOutboxSet() throws Exception {
    MerchantId merchant = new MerchantId("withdrawal-idempotency-merchant");
    seedAvailable(merchant, BigInteger.valueOf(1_000));
    WithdrawalService first = service(new JdbcTransactionManager(dataSource));
    WithdrawalService second = service(new JdbcTransactionManager(dataSource));

    try (var executor = Executors.newFixedThreadPool(2)) {
      List<Future<Object>> results =
          executor.invokeAll(
              List.of(
                  create(first, merchant, "withdrawal-shared-key-00001", "600"),
                  create(second, merchant, "withdrawal-shared-key-00001", "600")));
      UUID firstId = assertInstanceOf(UUID.class, outcome(results.get(0)));
      UUID secondId = assertInstanceOf(UUID.class, outcome(results.get(1)));
      assertEquals(firstId, secondId);
    }

    JdbcTransactionManager verification = new JdbcTransactionManager(dataSource);
    JdbcFundsStore funds = new JdbcFundsStore(verification);
    JdbcWithdrawalStore withdrawals = new JdbcWithdrawalStore(verification);
    assertEquals(1, withdrawals.findByMerchant(merchant).size());
    assertEquals(
        WithdrawalStatus.FUNDS_FROZEN,
        withdrawals.findByMerchant(merchant).getFirst().status());
    assertEquals("400", funds.balance(merchant, asset.id()).available().value());
    assertEquals("600", funds.balance(merchant, asset.id()).frozen().value());
    assertEquals(2, funds.findJournalsByMerchant(merchant).size());
    assertEquals(3, countWithdrawalOutbox(merchant));
  }

  private static Callable<Object> create(
      WithdrawalService service, MerchantId merchant, String key, String amount) {
    return () ->
        service
            .create(
                merchantActor(merchant),
                new CreateWithdrawalCommand(
                    merchant,
                    new IdempotencyKey(key),
                    CHAIN_ID,
                    TOKEN,
                    DESTINATION,
                    new AtomicAmount(amount)))
            .withdrawal()
            .id();
  }

  private static Object outcome(Future<Object> future) {
    try {
      return future.get();
    } catch (java.util.concurrent.ExecutionException exception) {
      return exception.getCause();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(exception);
    }
  }

  private static WithdrawalService service(JdbcTransactionManager transactions) {
    return new WithdrawalService(
        new JdbcAssetRegistry(transactions),
        new JdbcFundsStore(transactions),
        new JdbcWithdrawalStore(transactions),
        new OutboxFundsEventRecorder(new JdbcOutboxStore(transactions)),
        new DefaultAuthorizationService(),
        new InMemoryTransactionRuntimeStore(),
        new DisabledChainGateway(),
        SIGNER,
        new WithdrawalPolicy(BigInteger.valueOf(1_000_000)),
        TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        new JdbcReconciliationCaseStore(transactions),
        transactions,
        WithdrawalSettledObserver.noop(),
        1,
        Duration.ofSeconds(30),
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static void seedAvailable(MerchantId merchant, BigInteger amount) {
    JdbcTransactionManager transactions = new JdbcTransactionManager(dataSource);
    JdbcFundsStore funds = new JdbcFundsStore(transactions);
    UUID journalId = UUID.randomUUID();
    funds.appendJournal(
        new LedgerJournal(
            journalId,
            merchant,
            asset.id(),
            LedgerJournalType.DEPOSIT_CREDIT,
            "withdrawal-test-seed:" + journalId,
            null,
            NOW,
            List.of(
                new LedgerEntry(
                    UUID.randomUUID(),
                    journalId,
                    asset.id(),
                    LedgerAccountType.ASSET_CLEARING,
                    null,
                    LedgerDirection.DEBIT,
                    AtomicAmount.of(amount),
                    NOW),
                new LedgerEntry(
                    UUID.randomUUID(),
                    journalId,
                    asset.id(),
                    LedgerAccountType.MERCHANT_AVAILABLE,
                    merchant,
                    LedgerDirection.CREDIT,
                    AtomicAmount.of(amount),
                    NOW))));
  }

  private static long countWithdrawalOutbox(MerchantId merchant) {
    try (var connection = dataSource.getConnection();
        var statement =
            connection.prepareStatement(
                "select count(*) from outbox_event where aggregate_type in "
                    + "('withdrawal', 'ledger_journal') and payload::text like ?")) {
      statement.setString(1, "%" + merchant.value() + "%");
      try (var rows = statement.executeQuery()) {
        rows.next();
        return rows.getLong(1);
      }
    } catch (java.sql.SQLException exception) {
      throw new IllegalStateException(exception);
    }
  }

  private static ActorPrincipal merchantActor(MerchantId merchant) {
    return new ActorPrincipal(
        "merchant-service",
        ActorType.SERVICE_ACCOUNT,
        Set.of(ActorRole.MERCHANT_API),
        Set.of(merchant.value()),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }

  private static EvmAddress address(String octet) {
    return EvmAddress.parse("0x" + octet.repeat(20));
  }
}
