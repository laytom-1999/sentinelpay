package io.sentinelpay.reconciliation;

/** Why a payment needs audited human follow-up instead of silent automated handling. */
public enum ReconciliationReason {
  RECEIPT_TIMEOUT,
  RECEIPT_REVERT,
  SUBMISSION_FAILED,
  BROADCAST_UNKNOWN,
  REORG_NO_REPLACEMENT,
  AMOUNT_OR_RECIPIENT_MISMATCH,
  WITHDRAWAL_CHAIN_UNCERTAIN,
  WITHDRAWAL_REORG,
  MANUAL_REQUEST
}
