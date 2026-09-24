package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.sentinelpay.domain.event.AggregateReference;
import io.sentinelpay.domain.event.EventEnvelope;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Duplicates never re-apply and out-of-order deliveries stay visible instead of rewriting history. */
class IdempotentEventConsumerTest {
  private static final UUID AGGREGATE_ID = UUID.randomUUID();
  private static final Instant BASE = Instant.parse("2026-07-30T00:00:00Z");

  @Test
  void theSameEventDeliveryIsAppliedExactlyOnce() {
    Fixture fixture = new Fixture();
    EventEnvelope envelope = envelope(UUID.randomUUID(), BASE);

    IdempotentEventConsumer.Outcome first = fixture.consumer.consume(envelope);
    IdempotentEventConsumer.Outcome replay = fixture.consumer.consume(envelope);

    assertEquals(IdempotentEventConsumer.Outcome.APPLIED, first);
    assertEquals(IdempotentEventConsumer.Outcome.DUPLICATE_SKIPPED, replay);
    assertEquals(1, fixture.applied.size());
    assertEquals("APPLIED", fixture.processed.outcomeFor(envelope.eventId()).orElseThrow());
  }

  @Test
  void anEventOlderThanTheNewestAppliedEventIsRejectedWithoutSideEffects() {
    Fixture fixture = new Fixture();
    fixture.consumer.consume(envelope(UUID.randomUUID(), BASE.plusSeconds(10)));

    EventEnvelope late = envelope(UUID.randomUUID(), BASE);
    IdempotentEventConsumer.Outcome outcome = fixture.consumer.consume(late);

    assertEquals(IdempotentEventConsumer.Outcome.OUT_OF_ORDER_REJECTED, outcome);
    assertEquals(1, fixture.applied.size());
    assertEquals("OUT_OF_ORDER_REJECTED", fixture.processed.outcomeFor(late.eventId()).orElseThrow());
  }

  @Test
  void aHandlerFailureKeepsTheEventDeliverableForRetry() {
    InMemoryProcessedEventStore processed = new InMemoryProcessedEventStore();
    EventEnvelope envelope = envelope(UUID.randomUUID(), BASE);
    IdempotentEventConsumer consumer =
        new IdempotentEventConsumer(
            processed, new InMemoryEventOrderTracker(), event -> {
              throw new IllegalStateException("Simulated projection failure");
            });

    assertThrows(IllegalStateException.class, () -> consumer.consume(envelope));
    assertEquals(true, processed.outcomeFor(envelope.eventId()).isEmpty());
  }

  @Test
  void distinctAggregatesTrackTheirOwnOrdering() {
    Fixture fixture = new Fixture();
    fixture.consumer.consume(envelope(UUID.randomUUID(), BASE.plusSeconds(10), UUID.randomUUID()));

    EventEnvelope otherAggregate = envelope(UUID.randomUUID(), BASE);
    assertEquals(IdempotentEventConsumer.Outcome.APPLIED, fixture.consumer.consume(otherAggregate));
    assertEquals(2, fixture.applied.size());
  }

  private static EventEnvelope envelope(UUID eventId, Instant occurredAt) {
    return envelope(eventId, occurredAt, AGGREGATE_ID);
  }

  private static EventEnvelope envelope(UUID eventId, Instant occurredAt, UUID aggregateId) {
    return new EventEnvelope(
        eventId,
        "payment.created.v1",
        1,
        occurredAt,
        new AggregateReference("payment", aggregateId),
        "demo-merchant",
        "trace-test",
        Map.of("paymentId", aggregateId.toString()));
  }

  private static final class Fixture {
    private final InMemoryProcessedEventStore processed = new InMemoryProcessedEventStore();
    private final List<EventEnvelope> applied = new ArrayList<>();
    private final IdempotentEventConsumer consumer =
        new IdempotentEventConsumer(processed, new InMemoryEventOrderTracker(), applied::add);
  }
}
