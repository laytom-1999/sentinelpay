package io.sentinelpay.chain.gateway;

import java.math.BigInteger;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/** Auditable evidence for a successful eth_call against a pinned block. */
public record ChainSimulationEvidence(
    BigInteger blockNumber, String returnData, String providerHost, Instant simulatedAt) {
  public ChainSimulationEvidence {
    Objects.requireNonNull(blockNumber, "Simulation block number must not be null");
    Objects.requireNonNull(returnData, "Simulation return data must not be null");
    Objects.requireNonNull(providerHost, "Simulation provider must not be null");
    Objects.requireNonNull(simulatedAt, "Simulation time must not be null");
    if (blockNumber.signum() < 0 || !returnData.startsWith("0x") || providerHost.isBlank()) {
      throw new IllegalArgumentException("Simulation evidence contains invalid fields");
    }
    returnData = returnData.toLowerCase(Locale.ROOT);
  }
}
