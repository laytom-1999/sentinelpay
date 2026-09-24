package io.sentinelpay.chain.transaction;

/** Stored chain-transaction evidence status; it does not replace the payment aggregate state. */
public enum ChainTransactionStatus {
  SUBMITTED,
  CONFIRMED,
  REORGED,
  REVERTED,
  EXPIRED
}
