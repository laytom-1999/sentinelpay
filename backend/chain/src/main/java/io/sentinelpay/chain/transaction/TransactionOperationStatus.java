package io.sentinelpay.chain.transaction;

public enum TransactionOperationStatus {
  PREPARED,
  SIGNED,
  BROADCAST_ACCEPTED,
  BROADCAST_UNKNOWN,
  CONFIRMED,
  FINALIZED,
  FAILED,
  DROPPED,
  REORGED
}
