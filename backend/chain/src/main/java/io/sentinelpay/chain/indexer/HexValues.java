package io.sentinelpay.chain.indexer;

import java.util.Locale;
import java.util.Objects;

final class HexValues {
  private static final String HASH_PATTERN = "(?i)^0x[0-9a-f]{64}$";
  private static final String HEX_PATTERN = "(?i)^0x[0-9a-f]*$";

  private HexValues() {}

  static String hash(String value, String fieldName) {
    Objects.requireNonNull(value, fieldName + " must not be null");
    if (!value.matches(HASH_PATTERN)) {
      throw new IllegalArgumentException(fieldName + " must be a 32-byte hexadecimal value");
    }
    return value.toLowerCase(Locale.ROOT);
  }

  static String data(String value, String fieldName) {
    Objects.requireNonNull(value, fieldName + " must not be null");
    if (!value.matches(HEX_PATTERN) || (value.length() - 2) % 2 != 0) {
      throw new IllegalArgumentException(fieldName + " must be an even-length hexadecimal value");
    }
    return value.toLowerCase(Locale.ROOT);
  }
}
