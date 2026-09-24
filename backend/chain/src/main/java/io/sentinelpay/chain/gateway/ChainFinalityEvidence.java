package io.sentinelpay.chain.gateway;

import java.math.BigInteger;
import java.time.Instant;
import java.util.Objects;

/** Optional RPC safe/finalized tag evidence; confirmation count remains the decision rule. */
public record ChainFinalityEvidence(
    BigInteger safeBlockNumber, BigInteger finalizedBlockNumber, Instant observedAt) {
  public ChainFinalityEvidence {
    Objects.requireNonNull(observedAt, "Observation time must not be null");
    if (safeBlockNumber == null && finalizedBlockNumber == null) {
      throw new IllegalArgumentException("At least one finality tag must be available");
    }
    if ((safeBlockNumber != null && safeBlockNumber.signum() < 0)
        || (finalizedBlockNumber != null && finalizedBlockNumber.signum() < 0)) {
      throw new IllegalArgumentException("Finality tag block numbers must not be negative");
    }
  }
}
