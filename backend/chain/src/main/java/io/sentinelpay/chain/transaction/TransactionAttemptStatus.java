package io.sentinelpay.chain.transaction;

public enum TransactionAttemptStatus {
  PREPARED,
  SIGNED,
  BROADCAST_ACCEPTED,
  BROADCAST_UNKNOWN,
  CONFIRMED,
  FINALIZED,
  REJECTED,
  DROPPED,
  REORGED
}
