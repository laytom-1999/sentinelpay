package io.sentinelpay.agent.approval;

/** Rejects approval lifecycle moves that skip or revisit decisions. */
public final class InvalidApprovalTransitionException extends RuntimeException {
  public InvalidApprovalTransitionException(ApprovalStatus from, ApprovalStatus to) {
    super("Approval request cannot move from " + from + " to " + to);
  }
}
