package io.sentinelpay.domain.payment;

import java.util.Objects;

/** Stable merchant identifier carried by every payment aggregate and repository query. */
public record MerchantId(String value) {
  private static final String PATTERN = "[A-Za-z0-9][A-Za-z0-9_-]{0,127}";

  public MerchantId {
    Objects.requireNonNull(value, "merchant ID must not be null");
    if (!value.matches(PATTERN)) {
      throw new IllegalArgumentException("Merchant ID must be 1 to 128 URL-safe characters");
    }
  }
}
