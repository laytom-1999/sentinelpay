package io.sentinelpay.domain.model;

import java.util.Locale;
import java.util.Objects;

/** A validated, lower-case canonical EVM address. */
public record EvmAddress(String canonical) {
  private static final String EVM_ADDRESS_PATTERN = "(?i)^0x[0-9a-f]{40}$";

  public EvmAddress {
    Objects.requireNonNull(canonical, "canonical must not be null");
    if (!canonical.matches(EVM_ADDRESS_PATTERN)) {
      throw new IllegalArgumentException("Value is not a valid EVM address");
    }
    canonical = canonical.toLowerCase(Locale.ROOT);
  }

  public static EvmAddress parse(String address) {
    return new EvmAddress(address);
  }
}
