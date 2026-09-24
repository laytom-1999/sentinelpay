package io.sentinelpay.domain.payment;

/** Payment lifecycle. FINALIZED is the only successfully completed terminal state. */
public enum PaymentStatus {
  CREATED,
  SUBMISSION_REQUESTED,
  BROADCAST_UNKNOWN,
  SUBMITTED,
  SUBMISSION_FAILED,
  CONFIRMED,
  FINALIZED,
  EXPIRED,
  REORGED,
  RECONCILIATION_REQUIRED,
  MANUALLY_RESOLVED
}
