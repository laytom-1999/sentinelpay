package io.sentinelpay.domain.model;

import java.util.Objects;

/** An opaque, client-supplied key unique within one merchant scope. */
public record IdempotencyKey(String value) {
  private static final int MIN_LENGTH = 16;
  private static final int MAX_LENGTH = 128;

  public IdempotencyKey {
    Objects.requireNonNull(value, "value must not be null");
    if (value.length() < MIN_LENGTH || value.length() > MAX_LENGTH || !value.matches("[\\x21-\\x7E]+")) {
      throw new IllegalArgumentException(
          "Idempotency key must contain 16 to 128 visible ASCII characters");
    }
  }
}
