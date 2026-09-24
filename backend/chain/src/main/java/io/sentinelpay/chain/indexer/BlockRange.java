package io.sentinelpay.chain.indexer;

import java.math.BigInteger;
import java.util.Objects;

/** Inclusive block range that may safely be queried in one log request. */
public record BlockRange(BigInteger fromInclusive, BigInteger toInclusive) {
  public BlockRange {
    Objects.requireNonNull(fromInclusive, "Range start must not be null");
    Objects.requireNonNull(toInclusive, "Range end must not be null");
    if (fromInclusive.signum() < 0 || toInclusive.signum() < 0 || fromInclusive.compareTo(toInclusive) > 0) {
      throw new IllegalArgumentException("Block range must be non-negative and ordered");
    }
  }
}
