package io.sentinelpay.chain.transaction;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Durable ownership of one signer nonce by one business operation. */
public record NonceReservation(
    UUID id,
    UUID operationId,
    ChainId chainId,
    EvmAddress signerAddress,
    BigInteger nonce,
    Instant createdAt) {
  public NonceReservation {
    Objects.requireNonNull(id, "Reservation ID must not be null");
    Objects.requireNonNull(operationId, "Operation ID must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(nonce, "Nonce must not be null");
    Objects.requireNonNull(createdAt, "Creation time must not be null");
    if (nonce.signum() < 0) {
      throw new IllegalArgumentException("Reserved nonce must not be negative");
    }
  }
}
