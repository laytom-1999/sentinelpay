package io.sentinelpay.reconciliation;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Append-only audit row naming who did what to a case and why. */
public record ReconciliationAction(
    UUID id,
    UUID caseId,
    ReconciliationCaseStatus action,
    String operatorId,
    String note,
    Instant occurredAt) {
  public ReconciliationAction {
    Objects.requireNonNull(id, "Action ID must not be null");
    Objects.requireNonNull(caseId, "Case ID must not be null");
    Objects.requireNonNull(action, "Action must not be null");
    Objects.requireNonNull(operatorId, "Operator identity must not be null");
    Objects.requireNonNull(occurredAt, "Action time must not be null");
    if (operatorId.isBlank()) {
      throw new IllegalArgumentException("Operator identity must not be blank");
    }
  }
}
