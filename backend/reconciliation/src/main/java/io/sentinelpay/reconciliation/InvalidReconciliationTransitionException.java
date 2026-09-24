package io.sentinelpay.reconciliation;

/** Rejects case state moves that skip or revisit lifecycle stages. */
public final class InvalidReconciliationTransitionException extends RuntimeException {
  public InvalidReconciliationTransitionException(
      ReconciliationCaseStatus from, ReconciliationCaseStatus to) {
    super("Reconciliation case cannot move from " + from + " to " + to);
  }
}
