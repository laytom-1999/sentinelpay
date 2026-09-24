package io.sentinelpay.agent.approval;

/** Approval lifecycle. APPROVED only records a controlled follow-up; it never executes an asset move. */
public enum ApprovalStatus {
  PENDING_APPROVAL,
  APPROVED,
  REJECTED,
  EXPIRED,
  CANCELLED;

  public boolean isTerminal() {
    return this != PENDING_APPROVAL;
  }
}
