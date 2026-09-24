package io.sentinelpay.payment;

import io.sentinelpay.domain.event.EventEnvelope;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Applies at-least-once domain events exactly once per event ID. Duplicates are skipped; events
 * older than the newest applied event of the same aggregate are never applied and stay visible as
 * out-of-order rows for manual review instead of silently rewriting history.
 */
public final class IdempotentEventConsumer {
  public enum Outcome {
    APPLIED,
    DUPLICATE_SKIPPED,
    OUT_OF_ORDER_REJECTED
  }

  private final ProcessedEventStore processed;
  private final EventOrderTracker orderTracker;
  private final Consumer<EventEnvelope> handler;
  private final TransactionRunner transactions;

  public IdempotentEventConsumer(
      ProcessedEventStore processed, EventOrderTracker orderTracker, Consumer<EventEnvelope> handler) {
    this(processed, orderTracker, handler, TransactionRunner.direct());
  }

  public IdempotentEventConsumer(
      ProcessedEventStore processed,
      EventOrderTracker orderTracker,
      Consumer<EventEnvelope> handler,
      TransactionRunner transactions) {
    this.processed = Objects.requireNonNull(processed, "Processed event store must not be null");
    this.orderTracker = Objects.requireNonNull(orderTracker, "Event order tracker must not be null");
    this.handler = Objects.requireNonNull(handler, "Event handler must not be null");
    this.transactions = Objects.requireNonNull(transactions, "Transaction runner must not be null");
  }

  public Outcome consume(EventEnvelope envelope) {
    Objects.requireNonNull(envelope, "Event envelope must not be null");
    return transactions.required(() -> consumeInTransaction(envelope));
  }

  private Outcome consumeInTransaction(EventEnvelope envelope) {
    if (!processed.claim(envelope.eventId())) {
      processed.recordDuplicate(envelope.eventId());
      return Outcome.DUPLICATE_SKIPPED;
    }
    try {
      UUID aggregateId = envelope.aggregate().id();
      if (orderTracker.isOutOfOrder(aggregateId, envelope.occurredAt())) {
        processed.complete(envelope.eventId(), Outcome.OUT_OF_ORDER_REJECTED.name());
        return Outcome.OUT_OF_ORDER_REJECTED;
      }
      handler.accept(envelope);
      processed.complete(envelope.eventId(), Outcome.APPLIED.name());
      orderTracker.observe(aggregateId, envelope.occurredAt());
      return Outcome.APPLIED;
    } catch (RuntimeException | Error failure) {
      processed.release(envelope.eventId());
      throw failure;
    }
  }

  /** Tracks the newest applied occurrence time per aggregate. */
  public interface EventOrderTracker {
    boolean isOutOfOrder(UUID aggregateId, Instant occurredAt);

    void observe(UUID aggregateId, Instant occurredAt);
  }
}
