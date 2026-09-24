package io.sentinelpay.payment;

import java.util.Optional;
import java.util.UUID;

/**
 * Idempotency ledger for at-least-once event sources. One row per processed event ID; the outcome
 * names how the delivery was treated so duplicates and out-of-order deliveries stay auditable.
 */
public interface ProcessedEventStore {
  Optional<String> outcomeFor(UUID eventId);

  /** Atomically claims the first delivery. Concurrent duplicates must return {@code false}. */
  boolean claim(UUID eventId);

  /** Completes an event already claimed by this consumer. */
  void complete(UUID eventId, String outcome);

  /** Releases a failed handler claim so the broker delivery can be retried. */
  void release(UUID eventId);

  /** Records an additional duplicate delivery without replacing the first processing outcome. */
  void recordDuplicate(UUID eventId);

  /** Backward-compatible one-step recording for callers with no side effect to protect. */
  default void record(UUID eventId, String outcome) {
    if (claim(eventId)) {
      complete(eventId, outcome);
    }
  }

  /** Aggregate count per outcome for operational gauges. */
  long countByOutcome(String outcome);
}
