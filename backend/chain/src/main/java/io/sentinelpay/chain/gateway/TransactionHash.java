package io.sentinelpay.chain.gateway;

import java.util.Locale;
import java.util.Objects;

/** Canonical transaction hash representation. */
public record TransactionHash(String value) {
  private static final String HASH_PATTERN = "(?i)^0x[0-9a-f]{64}$";

  public TransactionHash {
    Objects.requireNonNull(value, "Transaction hash must not be null");
    if (!value.matches(HASH_PATTERN)) {
      throw new IllegalArgumentException("Transaction hash must be a 32-byte hexadecimal value");
    }
    value = value.toLowerCase(Locale.ROOT);
  }
}
