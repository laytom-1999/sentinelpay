package io.sentinelpay.payment;

import io.sentinelpay.domain.payment.PaymentIntent;
import java.time.Duration;

/** Keeps offline and legacy call sites free of metrics side effects. */
enum NoopPaymentFinalizedObserver implements PaymentFinalizedObserver {
  INSTANCE;

  @Override
  public void finalized(PaymentIntent payment, Duration latency) {
    // Deliberately empty: no metrics side effect.
  }
}
