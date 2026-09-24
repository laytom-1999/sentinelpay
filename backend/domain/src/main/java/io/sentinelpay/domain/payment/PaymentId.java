package io.sentinelpay.domain.payment;

import java.util.Objects;
import java.util.UUID;

/** UUID identity of a payment intent. */
public record PaymentId(UUID value) {
  public PaymentId {
    Objects.requireNonNull(value, "payment ID must not be null");
  }
}
