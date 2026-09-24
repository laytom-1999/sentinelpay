package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.messaging.KafkaDomainEventReceiver;
import io.sentinelpay.app.messaging.KafkaEventEnvelopeCodec;
import io.sentinelpay.app.messaging.KafkaOutboxEventPublisher;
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
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.CreatePaymentCommand;
import io.sentinelpay.payment.IdempotentEventConsumer;
import io.sentinelpay.payment.JdbcEventOrderTracker;
import io.sentinelpay.payment.JdbcOutboxStore;
import io.sentinelpay.payment.JdbcPaymentIntentRepository;
import io.sentinelpay.payment.JdbcProcessedEventStore;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.payment.OutboxRecord;
import io.sentinelpay.payment.PaymentApplicationService;
import io.sentinelpay.payment.PaymentOutboxRecorder;
import io.sentinelpay.payment.PollingOutboxPublisher;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.redpanda.RedpandaContainer;

/** Real broker proof for durable outbox publication and restart-safe duplicate consumption. */
@Testcontainers(disabledWithoutDocker = true)
class RedpandaOutboxIntegrationTest {
  private static final Instant NOW = Instant.parse("2026-08-10T01:00:00Z");
  private static final String MERCHANT_ID = "demo-merchant";
  private static final String TOPIC = "payment.created.v1";
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of(MERCHANT_ID),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  @Container
  static final RedpandaContainer REDPANDA =
      new RedpandaContainer("docker.redpanda.com/redpandadata/redpanda:v24.3.17");

  private static PGSimpleDataSource dataSource;
  private JdbcTransactionManager transactions;
  private JdbcOutboxStore outbox;

  @BeforeAll
  static void prepareInfrastructure() throws Exception {
    dataSource = dataSource();
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    try (AdminClient admin =
        AdminClient.create(
            Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, REDPANDA.getBootstrapServers()))) {
      admin.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1))).all().get();
    }
  }

  @BeforeEach
  void resetDatabase() throws Exception {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute(
          "truncate table event_delivery_audit, event_order_cursor, reconciliation_action, "
              + "reconciliation_case, processed_event, outbox_event, payment_timeline_event, "
              + "chain_transaction, payment_intent cascade");
    }
    transactions = new JdbcTransactionManager(dataSource);
    outbox = new JdbcOutboxStore(transactions);
  }

  @Test
  void outboxPublishAndDuplicateLedgerSurviveConsumerRestart() {
    PaymentApplicationService payments =
        new PaymentApplicationService(
            new JdbcPaymentIntentRepository(transactions),
            new DefaultAuthorizationService(),
            new PaymentOutboxRecorder(outbox),
            transactions,
            Clock.fixed(NOW, ZoneOffset.UTC));
    payments.create(MERCHANT, command());
    OutboxRecord record = outbox.claimUnpublished(1).getFirst();
    outbox.releaseClaim(record.id());

    KafkaEventEnvelopeCodec codec = new KafkaEventEnvelopeCodec(new ObjectMapper());
    try (Producer<String, String> producer = producer()) {
      KafkaOutboxEventPublisher broker =
          new KafkaOutboxEventPublisher(producer, codec, Duration.ofSeconds(10));
      assertEquals(
          1,
          new PollingOutboxPublisher(
                  outbox, broker, Clock.fixed(NOW.plusSeconds(1), ZoneOffset.UTC), 10)
              .publishBatch());
      assertEquals(0, outbox.unpublishedCount());
      broker.publish(record);

      JdbcProcessedEventStore processed = new JdbcProcessedEventStore(transactions);
      List<UUID> applied = new ArrayList<>();
      String groupId = "sentinelpay-it-" + UUID.randomUUID();
      try (KafkaDomainEventReceiver receiver =
          receiver(groupId, codec, processed, applied)) {
        assertEquals(2, pollUntil(receiver, 2));
      }

      assertEquals(1, applied.size());
      assertEquals(1, processed.countByOutcome("APPLIED"));
      assertEquals(1, processed.countByOutcome("DUPLICATE_SKIPPED"));

      broker.publish(record);
      try (KafkaDomainEventReceiver restarted =
          receiver(groupId, codec, processed, applied)) {
        assertEquals(1, pollUntil(restarted, 1));
      }

      assertEquals(1, applied.size());
      assertEquals(2, processed.countByOutcome("DUPLICATE_SKIPPED"));
    }
  }

  private KafkaDomainEventReceiver receiver(
      String groupId,
      KafkaEventEnvelopeCodec codec,
      JdbcProcessedEventStore processed,
      List<UUID> applied) {
    IdempotentEventConsumer consumer =
        new IdempotentEventConsumer(
            processed,
            new JdbcEventOrderTracker(transactions),
            event -> applied.add(event.eventId()),
            transactions);
    return new KafkaDomainEventReceiver(
        new KafkaConsumer<>(consumerProperties(groupId)), codec, consumer, List.of(TOPIC));
  }

  private static int pollUntil(KafkaDomainEventReceiver receiver, int expected) {
    Instant deadline = Instant.now().plusSeconds(20);
    int received = 0;
    while (received < expected && Instant.now().isBefore(deadline)) {
      received += receiver.pollBatch(Duration.ofMillis(500));
    }
    return received;
  }

  private static Producer<String, String> producer() {
    return new KafkaProducer<>(
        Map.of(
            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
            REDPANDA.getBootstrapServers(),
            ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
            StringSerializer.class,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
            StringSerializer.class,
            ProducerConfig.ACKS_CONFIG,
            "all",
            ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
            true));
  }

  private static Map<String, Object> consumerProperties(String groupId) {
    return Map.of(
        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
        REDPANDA.getBootstrapServers(),
        ConsumerConfig.GROUP_ID_CONFIG,
        groupId,
        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
        StringDeserializer.class,
        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
        StringDeserializer.class,
        ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
        false,
        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
        "earliest");
  }

  private static CreatePaymentCommand command() {
    return new CreatePaymentCommand(
        new MerchantId(MERCHANT_ID),
        new IdempotencyKey("redpanda-outbox-key-001"),
        new ChainId(31_337),
        new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount("12500000"),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"));
  }

  private static PGSimpleDataSource dataSource() {
    PGSimpleDataSource source = new PGSimpleDataSource();
    source.setUrl(POSTGRES.getJdbcUrl());
    source.setUser(POSTGRES.getUsername());
    source.setPassword(POSTGRES.getPassword());
    return source;
  }
}
