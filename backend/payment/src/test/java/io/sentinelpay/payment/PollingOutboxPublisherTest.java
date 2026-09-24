package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Covers the restart-safe at-least-once delivery contract of the polling publisher. */
class PollingOutboxPublisherTest {
  private static final Instant NOW = Instant.parse("2026-07-30T00:00:00Z");
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Test
  void aPublisherCrashMidBatchLeavesUnpublishedRecordsForTheRestartedPublisher() {
    InMemoryOutboxStore outbox = new InMemoryOutboxStore();
    seedThreePayments(outbox);
    assertEquals(3, outbox.unpublishedCount());

    RecordingPublisher broker = RecordingPublisher.failOnCall(2);
    int firstRun =
        new PollingOutboxPublisher(outbox, broker, Clock.fixed(NOW, ZoneOffset.UTC), 10).publishBatch();

    assertEquals(1, firstRun);
    assertEquals(2, outbox.unpublishedCount());

    RecordingPublisher recoveredBroker = RecordingPublisher.alwaysSucceed();
    int secondRun =
        new PollingOutboxPublisher(outbox, recoveredBroker, Clock.fixed(NOW.plusSeconds(30), ZoneOffset.UTC), 10)
            .publishBatch();

    assertEquals(2, secondRun);
    assertEquals(0, outbox.unpublishedCount());
    assertEquals(3, broker.delivered.size() + recoveredBroker.delivered.size());
    outbox.snapshot().forEach(record -> assertTrue(record.published()));
  }

  @Test
  void publishedRecordsAreNeverClaimedAgain() {
    InMemoryOutboxStore outbox = new InMemoryOutboxStore();
    seedThreePayments(outbox);
    RecordingPublisher broker = RecordingPublisher.alwaysSucceed();
    PollingOutboxPublisher publisher =
        new PollingOutboxPublisher(outbox, broker, Clock.fixed(NOW, ZoneOffset.UTC), 10);

    publisher.publishBatch();
    int rerun = publisher.publishBatch();

    assertEquals(0, rerun);
    assertEquals(3, broker.delivered.size());
  }

  @Test
  void topicsFollowTheEventWireNames() {
    InMemoryOutboxStore outbox = new InMemoryOutboxStore();
    seedThreePayments(outbox);
    RecordingPublisher broker = RecordingPublisher.alwaysSucceed();

    new PollingOutboxPublisher(outbox, broker, Clock.fixed(NOW, ZoneOffset.UTC), 10).publishBatch();

    assertTrue(broker.topics.stream().allMatch(topic -> topic.equals("payment.created.v1")));
  }

  private static void seedThreePayments(InMemoryOutboxStore outbox) {
    PaymentApplicationService service =
        new PaymentApplicationService(
            new InMemoryPaymentIntentRepository(),
            new DefaultAuthorizationService(),
            new PaymentOutboxRecorder(outbox),
            Clock.fixed(NOW, ZoneOffset.UTC));
    for (int index = 1; index <= 3; index++) {
      service.create(
          MERCHANT,
          new CreatePaymentCommand(
              new MerchantId("demo-merchant"),
              new IdempotencyKey("outbox-publisher-key-%05d".formatted(index)),
              new ChainId(31_337),
              new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
              new AtomicAmount("12500000"),
              EvmAddress.parse("0x2222222222222222222222222222222222222222")));
    }
  }

  private static final class RecordingPublisher implements EventPublisher {
    private final int failingCall;
    private final List<UUID> delivered = new ArrayList<>();
    private final List<String> topics = new ArrayList<>();
    private int calls;

    private RecordingPublisher(int failingCall) {
      this.failingCall = failingCall;
    }

    static RecordingPublisher alwaysSucceed() {
      return new RecordingPublisher(0);
    }

    static RecordingPublisher failOnCall(int callNumber) {
      return new RecordingPublisher(callNumber);
    }

    @Override
    public void publish(OutboxRecord record) {
      calls++;
      if (failingCall > 0 && calls == failingCall) {
        throw new IllegalStateException("Simulated broker outage");
      }
      assertFalse(record.payloadJson().isBlank());
      delivered.add(record.id());
      topics.add(record.eventType().wireName());
    }
  }
}
