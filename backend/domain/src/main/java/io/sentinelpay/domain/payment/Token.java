package io.sentinelpay.domain.payment;

import io.sentinelpay.domain.model.EvmAddress;
import java.util.Objects;

/** Canonical token contract and its fixed display precision for one payment intent. */
public record Token(EvmAddress address, int decimals) {
  public Token {
    Objects.requireNonNull(address, "token address must not be null");
    if (decimals < 0 || decimals > 255) {
      throw new IllegalArgumentException("Token decimals must be between 0 and 255");
    }
  }
}
