package io.sentinelpay.domain.event;

/** Versioned messages published only after their database transaction commits. */
public enum OutboxEventType {
  PAYMENT_CREATED_V1("payment.created.v1"),
  PAYMENT_SUBMISSION_REQUESTED_V1("payment.submission_requested.v1"),
  PAYMENT_BROADCAST_UNKNOWN_V1("payment.broadcast_unknown.v1"),
  PAYMENT_TRANSACTION_SUBMITTED_V1("payment.transaction_submitted.v1"),
  PAYMENT_TRANSACTION_CONFIRMED_V1("payment.transaction_confirmed.v1"),
  PAYMENT_FINALIZED_V1("payment.finalized.v1"),
  PAYMENT_REQUIRES_RECONCILIATION_V1("payment.requires_reconciliation.v1"),
  REORG_DETECTED_V1("payment.reorg_detected.v1"),
  DEPOSIT_DETECTED_V1("deposit.detected.v1"),
  DEPOSIT_CREDITED_V1("deposit.credited.v1"),
  DEPOSIT_REVERSED_V1("deposit.reversed.v1"),
  WITHDRAWAL_REQUESTED_V1("withdrawal.requested.v1"),
  WITHDRAWAL_FUNDS_FROZEN_V1("withdrawal.funds_frozen.v1"),
  WITHDRAWAL_SUBMISSION_PENDING_V1("withdrawal.submission_pending.v1"),
  WITHDRAWAL_BROADCAST_UNKNOWN_V1("withdrawal.broadcast_unknown.v1"),
  WITHDRAWAL_CONFIRMING_V1("withdrawal.confirming.v1"),
  WITHDRAWAL_SETTLED_V1("withdrawal.settled.v1"),
  WITHDRAWAL_FAILED_RELEASED_V1("withdrawal.failed_released.v1"),
  WITHDRAWAL_RECONCILIATION_REQUIRED_V1("withdrawal.reconciliation_required.v1"),
  LEDGER_JOURNAL_POSTED_V1("ledger.journal_posted.v1");

  private final String wireName;

  OutboxEventType(String wireName) {
    this.wireName = wireName;
  }

  public String wireName() {
    return wireName;
  }
}
