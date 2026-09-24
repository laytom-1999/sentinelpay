package io.sentinelpay.funds;

/** Auditable ERC20 withdrawal lifecycle. Unknown broadcast evidence never implies release. */
public enum WithdrawalStatus {
  REQUESTED,
  FUNDS_FROZEN,
  SUBMISSION_PENDING,
  BROADCAST_UNKNOWN,
  CONFIRMING,
  SETTLED,
  FAILED_RELEASED,
  RECONCILIATION_REQUIRED
}
