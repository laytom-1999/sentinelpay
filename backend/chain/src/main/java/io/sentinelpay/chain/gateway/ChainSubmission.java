package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Objects;

/** Evidence returned by the controlled gateway after it accepts a transaction for broadcast. */
public record ChainSubmission(
    TransactionHash transactionHash, EvmAddress signerAddress, BigInteger nonce, Instant submittedAt) {
  public ChainSubmission {
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(nonce, "Transaction nonce must not be null");
    Objects.requireNonNull(submittedAt, "Submission time must not be null");
    if (nonce.signum() < 0) {
      throw new IllegalArgumentException("Transaction nonce must not be negative");
    }
  }
}
