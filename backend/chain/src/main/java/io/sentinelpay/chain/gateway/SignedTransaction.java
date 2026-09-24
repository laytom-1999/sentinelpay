package io.sentinelpay.chain.gateway;

import java.util.Locale;
import java.util.Objects;

/** Signed bytes and their local Ethereum transaction hash, persisted before RPC broadcast. */
public record SignedTransaction(
    PreparedTransaction prepared, String rawTransaction, TransactionHash transactionHash) {
  public SignedTransaction {
    Objects.requireNonNull(prepared, "Prepared transaction must not be null");
    Objects.requireNonNull(rawTransaction, "Raw transaction must not be null");
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    if (!rawTransaction.startsWith("0x")) {
      throw new IllegalArgumentException("Raw transaction must be 0x-prefixed");
    }
    rawTransaction = rawTransaction.toLowerCase(Locale.ROOT);
  }
}
