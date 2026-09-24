package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.JdbcPaymentIntentRepository;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Real PostgreSQL verification of the JDBC repository: replay, conflict, transitions, concurrency. */
@Testcontainers(disabledWithoutDocker = true)
class JdbcPaymentIntentRepositoryPostgresTest {
  private static final Instant BASE = Instant.parse("2026-08-05T00:00:00Z");

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  private static PGSimpleDataSource dataSource;
  private static JdbcPaymentIntentRepository repository;
  private static int sequence;

  @BeforeAll
  static void migrate() {
    dataSource = dataSource();
    Flyway.configure()
        .dataSource(dataSource)
        .locations("classpath:db/migration")
        .load()
        .migrate();
    repository = new JdbcPaymentIntentRepository(dataSource);
  }

  @Test
  void roundTripPersistsAmountStatusAndTimeline() {
    PaymentIntent payment = payment("jdbc-roundtrip-key", "demo-merchant");

    repository.insertIfAbsent(payment);
    PaymentIntent loaded =
        repository.findByMerchantIdAndId("demo-merchant", payment.id().value()).orElseThrow();

    assertEquals(payment.id(), loaded.id());
    assertEquals(PaymentStatus.CREATED, loaded.status());
    assertEquals("12500000", loaded.amount().value());
    assertEquals(1, loaded.timeline().size());
  }

  @Test
  void replayingTheSameKeyReturnsTheOriginalPayment() {
    PaymentIntent payment = payment("jdbc-replay-key-0001", "demo-merchant");

    assertTrue(repository.insertIfAbsent(payment).isEmpty());
    PaymentIntent replay = newPaymentWithKey("jdbc-replay-key-0001", "demo-merchant");
    Optional<PaymentIntent> existing = repository.insertIfAbsent(replay);

    assertTrue(existing.isPresent());
    assertEquals(payment.id(), existing.orElseThrow().id());
  }

  @Test
  void savePersistsStateTransitionsAndTimelineEntries() {
    PaymentIntent payment = payment("jdbc-save-key-00001", "demo-merchant");
    repository.insertIfAbsent(payment);

    payment.transitionTo(PaymentStatus.SUBMISSION_REQUESTED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(1));
    payment.transitionTo(PaymentStatus.SUBMITTED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(2));
    repository.save(payment);

    PaymentIntent reloaded =
        repository.findByMerchantIdAndId("demo-merchant", payment.id().value()).orElseThrow();
    assertEquals(PaymentStatus.SUBMITTED, reloaded.status());
    assertEquals(3, reloaded.timeline().size());
    assertEquals(BASE.plusSeconds(2), reloaded.updatedAt());
  }

  @Test
  void concurrentSameKeyRequestsCreateExactlyOneRow() throws Exception {
    String key = "jdbc-concurrency-key-001";
    PaymentIntent candidate = payment(key, "demo-merchant");
    int threads = 8;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(threads);
    Set<UUID> observedIds = ConcurrentHashMap.newKeySet();

    for (int index = 0; index < threads; index++) {
      pool.submit(
          () -> {
            try {
              start.await();
              Optional<PaymentIntent> existing = repository.insertIfAbsent(candidate);
              observedIds.add(existing.map(PaymentIntent::id).orElse(candidate.id()).value());
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
            } finally {
              done.countDown();
            }
          });
    }
    start.countDown();
    assertTrue(done.await(30, TimeUnit.SECONDS));
    pool.shutdownNow();

    assertEquals(1, observedIds.size());
    assertEquals(1, countRowsFor("demo-merchant", key));
  }

  @Test
  void merchantScopedReadsDoNotLeakAcrossTenants() {
    PaymentIntent first = payment("jdbc-tenant-key-0001", "merchant-alpha");
    PaymentIntent second = payment("jdbc-tenant-key-0001", "merchant-beta");
    repository.insertIfAbsent(first);
    repository.insertIfAbsent(second);

    assertTrue(repository.findByMerchantIdAndId("merchant-beta", first.id().value()).isEmpty());
    assertTrue(repository.findByMerchantIdAndId("merchant-alpha", second.id().value()).isEmpty());

    List<PaymentIntent> alphaList = repository.findByMerchantId("merchant-alpha");
    assertTrue(alphaList.stream().allMatch(p -> p.merchantId().value().equals("merchant-alpha")));
    assertTrue(alphaList.stream().anyMatch(p -> p.id().equals(first.id())));
  }

  private static PaymentIntent payment(String idempotencyKey, String merchantId) {
    return newPaymentWithKey(idempotencyKey, merchantId);
  }

  private static synchronized PaymentIntent newPaymentWithKey(String idempotencyKey, String merchantId) {
    return PaymentIntent.create(
        new PaymentId(UUID.randomUUID()),
        new MerchantId(merchantId),
        new IdempotencyKey(idempotencyKey),
        RequestHash.sha256OfCanonicalUtf8("jdbc-integration:" + idempotencyKey + ":" + (sequence++)),
        new ChainId(31_337),
        new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount("12500000"),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"),
        BASE,
        ActorType.SERVICE_ACCOUNT);
  }

  private static int countRowsFor(String merchantId, String idempotencyKey) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                "select count(*) from payment_intent where merchant_id = ? and idempotency_key = ?")) {
      statement.setString(1, merchantId);
      statement.setString(2, idempotencyKey);
      try (ResultSet resultSet = statement.executeQuery()) {
        resultSet.next();
        return resultSet.getInt(1);
      }
    } catch (java.sql.SQLException exception) {
      throw new IllegalStateException("Unable to count payment rows", exception);
    }
  }

  private static PGSimpleDataSource dataSource() {
    PGSimpleDataSource source = new PGSimpleDataSource();
    source.setUrl(POSTGRES.getJdbcUrl());
    source.setUser(POSTGRES.getUsername());
    source.setPassword(POSTGRES.getPassword());
    return source;
  }
}
