package io.sentinelpay.payment;

import io.sentinelpay.domain.payment.PaymentIntent;
import java.time.Duration;

/** Observes finalization for latency metrics; observers never influence the state machine. */
public interface PaymentFinalizedObserver {
  void finalized(PaymentIntent payment, Duration latency);

  static PaymentFinalizedObserver noop() {
    return NoopPaymentFinalizedObserver.INSTANCE;
  }
}
