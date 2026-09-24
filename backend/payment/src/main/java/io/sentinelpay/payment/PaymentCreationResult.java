package io.sentinelpay.payment;

import io.sentinelpay.domain.payment.PaymentIntent;
import java.util.Objects;

/** Distinguishes an initial create from an idempotent replay without changing the resource body. */
public record PaymentCreationResult(PaymentIntent payment, boolean created) {
  public PaymentCreationResult {
    Objects.requireNonNull(payment, "payment must not be null");
  }
}
