package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.event.AggregateReference;
import io.sentinelpay.domain.event.EventEnvelope;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.CreatePaymentCommand;
import io.sentinelpay.payment.IdempotentEventConsumer;
import io.sentinelpay.payment.JdbcEventOrderTracker;
import io.sentinelpay.payment.JdbcOutboxStore;
import io.sentinelpay.payment.JdbcPaymentIntentRepository;
import io.sentinelpay.payment.JdbcProcessedEventStore;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.payment.OutboxRecorder;
import io.sentinelpay.payment.PaymentApplicationService;
import io.sentinelpay.payment.PaymentOutboxRecorder;
import io.sentinelpay.reconciliation.JdbcReconciliationCaseStore;
import io.sentinelpay.reconciliation.ReconciliationCase;
import io.sentinelpay.reconciliation.ReconciliationCaseStatus;
import io.sentinelpay.reconciliation.ReconciliationReason;
import io.sentinelpay.reconciliation.ReconciliationService;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Real PostgreSQL proof for atomic state/outbox writes, durable claims, and case audit storage. */
@Testcontainers(disabledWithoutDocker = true)
class OutboxReconciliationPostgresIntegrationTest {
  private static final Instant NOW = Instant.parse("2026-08-10T00:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final String MERCHANT_ID = "demo-merchant";
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of(MERCHANT_ID),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal OPERATOR =
      new ActorPrincipal(
          "ops-operator",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_OPERATOR),
          Set.of(MERCHANT_ID),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  private static PGSimpleDataSource dataSource;
  private JdbcTransactionManager transactions;
  private JdbcPaymentIntentRepository payments;
  private JdbcOutboxStore outbox;

  @BeforeAll
  static void migrate() {
    dataSource = dataSource();
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
  }

  @BeforeEach
  void reset() throws Exception {
    try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
      statement.execute(
          "truncate table event_delivery_audit, event_order_cursor, reconciliation_action, "
              + "reconciliation_case, processed_event, outbox_event, payment_timeline_event, "
              + "chain_transaction, payment_intent cascade");
    }
    transactions = new JdbcTransactionManager(dataSource);
    payments = new JdbcPaymentIntentRepository(transactions);
    outbox = new JdbcOutboxStore(transactions);
  }

  @Test
  void paymentAndOutboxCommitTogetherAndPreserveCanonicalPayload() {
    PaymentIntent created = service(new PaymentOutboxRecorder(outbox)).create(MERCHANT, command("atomic-ok-key-00001")).payment();

    assertTrue(payments.findByMerchantIdAndId(MERCHANT_ID, created.id().value()).isPresent());
    assertEquals(1, outbox.unpublishedCount());
    String payload = outbox.claimUnpublished(1).getFirst().payloadJson();
    assertFalse(payload.contains(" "), "Canonical JSON must be published byte-for-byte");
    assertTrue(payload.contains(created.id().value().toString()));
  }

  @Test
  void anOutboxFailureRollsBackThePaymentAndTimeline() {
    OutboxRecorder recorder = new PaymentOutboxRecorder(outbox);
    OutboxRecorder failing =
        (payment, eventType, occurredAt) -> {
          recorder.record(payment, eventType, occurredAt);
          throw new IllegalStateException("simulated outbox write failure");
        };

    assertThrows(
        IllegalStateException.class,
        () -> service(failing).create(MERCHANT, command("atomic-rollback-key-1")));

    assertTrue(payments.findByMerchantId(MERCHANT_ID).isEmpty());
    assertEquals(0, outbox.unpublishedCount());
  }

  @Test
  void outboxClaimsCanBeReleasedAndPublishedAfterAWorkerRestart() {
    service(new PaymentOutboxRecorder(outbox)).create(MERCHANT, command("claim-restart-key-001"));

    UUID eventId = outbox.claimUnpublished(10).getFirst().id();
    outbox.releaseClaim(eventId);
    assertEquals(eventId, outbox.claimUnpublished(10).getFirst().id());
    outbox.markPublished(eventId, NOW.plusSeconds(10));

    assertEquals(0, outbox.unpublishedCount());
    assertTrue(outbox.claimUnpublished(10).isEmpty());
  }

  @Test
  void processedLedgerAndOrderingSurviveConsumerRestarts() {
    JdbcProcessedEventStore processed = new JdbcProcessedEventStore(transactions);
    JdbcEventOrderTracker ordering = new JdbcEventOrderTracker(transactions);
    List<UUID> applied = new ArrayList<>();
    IdempotentEventConsumer first =
        new IdempotentEventConsumer(processed, ordering, event -> applied.add(event.eventId()));
    UUID aggregateId = UUID.randomUUID();
    EventEnvelope newest = envelope(UUID.randomUUID(), aggregateId, NOW.plusSeconds(10));

    assertEquals(IdempotentEventConsumer.Outcome.APPLIED, first.consume(newest));
    IdempotentEventConsumer restarted =
        new IdempotentEventConsumer(processed, new JdbcEventOrderTracker(transactions), event -> applied.add(event.eventId()));
    assertEquals(IdempotentEventConsumer.Outcome.DUPLICATE_SKIPPED, restarted.consume(newest));
    assertEquals(
        IdempotentEventConsumer.Outcome.OUT_OF_ORDER_REJECTED,
        restarted.consume(envelope(UUID.randomUUID(), aggregateId, NOW)));

    assertEquals(1, applied.size());
    assertEquals(1, processed.countByOutcome("DUPLICATE_SKIPPED"));
    assertEquals(1, processed.countByOutcome("OUT_OF_ORDER_REJECTED"));
  }

  @Test
  void reconciliationCaseAndActionsRoundTripThroughPostgres() {
    PaymentIntent payment =
        service(new PaymentOutboxRecorder(outbox)).create(MERCHANT, command("case-roundtrip-key-01")).payment();
    payment.transitionTo(PaymentStatus.SUBMISSION_REQUESTED, ActorType.SERVICE_ACCOUNT, NOW.plusSeconds(1));
    payment.transitionTo(PaymentStatus.SUBMISSION_FAILED, ActorType.SERVICE_ACCOUNT, NOW.plusSeconds(2));
    payments.save(payment);
    JdbcReconciliationCaseStore cases = new JdbcReconciliationCaseStore(transactions);
    ReconciliationService service =
        new ReconciliationService(
            cases,
            payments,
            new DefaultAuthorizationService(),
            new PaymentOutboxRecorder(outbox),
            transactions,
            Clock.fixed(NOW.plusSeconds(10), ZoneOffset.UTC));

    ReconciliationCase opened =
        service
            .open(
                OPERATOR,
                new MerchantId(MERCHANT_ID),
                payment.id(),
                ReconciliationReason.SUBMISSION_FAILED,
                "gateway:RPC_REJECTED")
            .orElseThrow();
    service.applyAction(OPERATOR, opened.id(), ReconciliationCaseStatus.INVESTIGATING, "checking RPC evidence");

    JdbcReconciliationCaseStore restarted = new JdbcReconciliationCaseStore(transactions);
    assertEquals(ReconciliationCaseStatus.INVESTIGATING, restarted.findById(opened.id()).orElseThrow().status());
    assertEquals(1, restarted.actionsFor(opened.id()).size());
    assertEquals(1, restarted.countOpen());
    assertEquals(
        PaymentStatus.RECONCILIATION_REQUIRED,
        payments.findByMerchantIdAndId(MERCHANT_ID, payment.id().value()).orElseThrow().status());
  }

  private PaymentApplicationService service(OutboxRecorder recorder) {
    return new PaymentApplicationService(
        payments, new DefaultAuthorizationService(), recorder, transactions, CLOCK);
  }

  private static CreatePaymentCommand command(String key) {
    return new CreatePaymentCommand(
        new MerchantId(MERCHANT_ID),
        new IdempotencyKey(key),
        new ChainId(31_337),
        new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount("12500000"),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"));
  }

  private static EventEnvelope envelope(UUID eventId, UUID aggregateId, Instant occurredAt) {
    return new EventEnvelope(
        eventId,
        "payment.created.v1",
        1,
        occurredAt,
        new AggregateReference("payment", aggregateId),
        MERCHANT_ID,
        "trace-integration",
        Map.of("paymentId", aggregateId.toString()));
  }

  private static PGSimpleDataSource dataSource() {
    PGSimpleDataSource source = new PGSimpleDataSource();
    source.setUrl(POSTGRES.getJdbcUrl());
    source.setUser(POSTGRES.getUsername());
    source.setPassword(POSTGRES.getPassword());
    return source;
  }
}
