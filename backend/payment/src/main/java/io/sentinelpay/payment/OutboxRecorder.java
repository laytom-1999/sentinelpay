package io.sentinelpay.payment;

import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.payment.PaymentIntent;
import java.time.Instant;

/**
 * Appends one outbox row per payment state change. Implementations must write the row in the same
 * database transaction as the payment mutation.
 */
public interface OutboxRecorder {
  void record(PaymentIntent payment, OutboxEventType eventType, Instant occurredAt);

  static OutboxRecorder noop() {
    return NoopOutboxRecorder.INSTANCE;
  }
}
