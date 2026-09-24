package io.sentinelpay.app.payment;

import io.sentinelpay.reconciliation.ReconciliationCase;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Wire shape for reconciliation cases; actions stay append-only audit rows. */
record ReconciliationCaseResponse(
    UUID id,
    UUID paymentId,
    UUID withdrawalId,
    String merchantId,
    String reason,
    String status,
    String evidence,
    String openedBy,
    Instant openedAt,
    Instant updatedAt,
    List<ActionResponse> actions) {
  static ReconciliationCaseResponse from(
      ReconciliationCase reconciliationCase,
      List<io.sentinelpay.reconciliation.ReconciliationAction> actions) {
    return new ReconciliationCaseResponse(
        reconciliationCase.id(),
        reconciliationCase.paymentId() == null ? null : reconciliationCase.paymentId().value(),
        reconciliationCase.withdrawalId(),
        reconciliationCase.merchantId().value(),
        reconciliationCase.reason().name(),
        reconciliationCase.status().name(),
        reconciliationCase.evidence(),
        reconciliationCase.openedBy(),
        reconciliationCase.openedAt(),
        reconciliationCase.updatedAt(),
        actions.stream().map(ActionResponse::from).toList());
  }

  record ActionResponse(UUID id, String action, String operatorId, String note, Instant occurredAt) {
    static ActionResponse from(io.sentinelpay.reconciliation.ReconciliationAction action) {
      return new ActionResponse(
          action.id(), action.action().name(), action.operatorId(), action.note(), action.occurredAt());
    }
  }
}
