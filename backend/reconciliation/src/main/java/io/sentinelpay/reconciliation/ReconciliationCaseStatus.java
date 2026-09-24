package io.sentinelpay.reconciliation;

import java.util.Set;

/**
 * Case lifecycle. Every move is an audited action; RESOLVED is the only terminal status and no
 * action ever moves an asset.
 */
public enum ReconciliationCaseStatus {
  OPEN,
  ACKNOWLEDGED,
  INVESTIGATING,
  RESOLVED,
  ESCALATED;

  public boolean canTransitionTo(ReconciliationCaseStatus target) {
    return allowedTargets().contains(target);
  }

  private Set<ReconciliationCaseStatus> allowedTargets() {
    return switch (this) {
      case OPEN -> Set.of(ACKNOWLEDGED, INVESTIGATING, RESOLVED, ESCALATED);
      case ACKNOWLEDGED -> Set.of(INVESTIGATING, RESOLVED, ESCALATED);
      case INVESTIGATING -> Set.of(RESOLVED, ESCALATED);
      case ESCALATED -> Set.of(RESOLVED);
      case RESOLVED -> Set.of();
    };
  }
}
