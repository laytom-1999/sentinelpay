package io.sentinelpay.domain.model;

import java.math.BigInteger;
import java.util.Objects;

/**
 * An unsigned token quantity expressed in its smallest unit. The canonical string form avoids
 * floating-point precision loss in JavaScript clients and JSON payloads.
 */
public record AtomicAmount(String value) {
  public AtomicAmount {
    Objects.requireNonNull(value, "value must not be null");
    if (!value.matches("0|[1-9][0-9]*")) {
      throw new IllegalArgumentException("Atomic amount must be a canonical unsigned decimal string");
    }
  }

  public static AtomicAmount of(BigInteger value) {
    Objects.requireNonNull(value, "value must not be null");
    if (value.signum() < 0) {
      throw new IllegalArgumentException("Atomic amount must not be negative");
    }
    return new AtomicAmount(value.toString());
  }

  public BigInteger asBigInteger() {
    return new BigInteger(value);
  }

  public boolean isPositive() {
    return asBigInteger().signum() > 0;
  }
}
