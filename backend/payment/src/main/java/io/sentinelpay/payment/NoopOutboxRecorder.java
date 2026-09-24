package io.sentinelpay.payment;

import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.payment.PaymentIntent;
import java.time.Instant;

/** Keeps offline and legacy call sites free of outbox side effects. */
enum NoopOutboxRecorder implements OutboxRecorder {
  INSTANCE;

  @Override
  public void record(PaymentIntent payment, OutboxEventType eventType, Instant occurredAt) {
    // Deliberately empty: no outbox side effect.
  }
}
