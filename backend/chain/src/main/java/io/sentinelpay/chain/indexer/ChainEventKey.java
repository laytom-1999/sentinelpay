package io.sentinelpay.chain.indexer;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.Objects;

/** Database-level identity for an EVM log: (chain_id, tx_hash, log_index). */
public record ChainEventKey(ChainId chainId, TransactionHash transactionHash, BigInteger logIndex) {
  public ChainEventKey {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    Objects.requireNonNull(logIndex, "Log index must not be null");
    if (logIndex.signum() < 0) {
      throw new IllegalArgumentException("Log index must not be negative");
    }
  }
}
