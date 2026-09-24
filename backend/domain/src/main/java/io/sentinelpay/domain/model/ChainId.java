package io.sentinelpay.domain.model;

/** A positive EVM chain identifier. */
public record ChainId(long value) {
  public ChainId {
    if (value <= 0) {
      throw new IllegalArgumentException("Chain ID must be positive");
    }
  }
}
