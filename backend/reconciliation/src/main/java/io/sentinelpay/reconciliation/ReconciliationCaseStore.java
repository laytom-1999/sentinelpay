package io.sentinelpay.reconciliation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Case persistence port. Implementations must enforce one non-resolved case per payment. */
public interface ReconciliationCaseStore {
  void save(ReconciliationCase reconciliationCase);

  Optional<ReconciliationCase> findById(UUID caseId);

  Optional<ReconciliationCase> findOpenByPaymentId(UUID paymentId);

  Optional<ReconciliationCase> findOpenByWithdrawalId(UUID withdrawalId);

  /** Merchant-scoped listing for operational consoles, newest first. */
  List<ReconciliationCase> findByMerchantId(String merchantId);

  /** Cross-tenant open-case count reserved for ops gauges. */
  long countOpen();

  void appendAction(ReconciliationAction action);

  List<ReconciliationAction> actionsFor(UUID caseId);
}
