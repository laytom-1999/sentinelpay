package io.sentinelpay.chain.gateway;

import java.math.BigInteger;
import java.util.Locale;
import java.util.Objects;

/** Receipt evidence returned by a chain gateway. */
public record ChainReceipt(
    TransactionHash transactionHash, boolean successful, BigInteger blockNumber, String blockHash) {
  private static final String HASH_PATTERN = "(?i)^0x[0-9a-f]{64}$";

  public ChainReceipt {
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    Objects.requireNonNull(blockNumber, "Receipt block number must not be null");
    Objects.requireNonNull(blockHash, "Receipt block hash must not be null");
    if (blockNumber.signum() < 0) {
      throw new IllegalArgumentException("Receipt block number must not be negative");
    }
    if (!blockHash.matches(HASH_PATTERN)) {
      throw new IllegalArgumentException("Receipt block hash must be a 32-byte hexadecimal value");
    }
    blockHash = blockHash.toLowerCase(Locale.ROOT);
  }
}
