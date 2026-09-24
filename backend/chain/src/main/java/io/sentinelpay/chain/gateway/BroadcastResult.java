package io.sentinelpay.chain.gateway;

import java.time.Instant;
import java.util.Objects;

/** Node acceptance evidence for the exact locally hashed signed bytes. */
public record BroadcastResult(TransactionHash transactionHash, String providerHost, Instant acceptedAt) {
  public BroadcastResult {
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    Objects.requireNonNull(providerHost, "Provider host must not be null");
    Objects.requireNonNull(acceptedAt, "Accepted time must not be null");
  }
}
