package io.sentinelpay.reconciliation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Local process adapter used until the PostgreSQL reconciliation adapter is introduced. */
public final class InMemoryReconciliationCaseStore implements ReconciliationCaseStore {
  private final ConcurrentHashMap<UUID, ReconciliationCase> casesById = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<UUID, List<ReconciliationAction>> actionsByCase =
      new ConcurrentHashMap<>();

  @Override
  public synchronized void save(ReconciliationCase reconciliationCase) {
    if (reconciliationCase.isOpen()) {
      Optional<ReconciliationCase> existing =
          reconciliationCase.paymentId() == null
              ? findOpenByWithdrawalId(reconciliationCase.withdrawalId())
              : findOpenByPaymentId(reconciliationCase.paymentId().value());
      if (existing.isPresent() && !existing.get().id().equals(reconciliationCase.id())) {
        throw new IllegalStateException("Aggregate already has an open reconciliation case");
      }
    }
    casesById.put(reconciliationCase.id(), reconciliationCase);
  }

  @Override
  public Optional<ReconciliationCase> findById(UUID caseId) {
    return Optional.ofNullable(casesById.get(caseId));
  }

  @Override
  public synchronized Optional<ReconciliationCase> findOpenByPaymentId(UUID paymentId) {
    return casesById.values().stream()
        .filter(ReconciliationCase::isOpen)
        .filter(reconciliationCase -> reconciliationCase.paymentId() != null)
        .filter(reconciliationCase -> reconciliationCase.paymentId().value().equals(paymentId))
        .findFirst();
  }

  @Override
  public synchronized Optional<ReconciliationCase> findOpenByWithdrawalId(UUID withdrawalId) {
    return casesById.values().stream()
        .filter(ReconciliationCase::isOpen)
        .filter(reconciliationCase -> withdrawalId.equals(reconciliationCase.withdrawalId()))
        .findFirst();
  }

  @Override
  public synchronized List<ReconciliationCase> findByMerchantId(String merchantId) {
    return casesById.values().stream()
        .filter(reconciliationCase -> reconciliationCase.merchantId().value().equals(merchantId))
        .sorted(Comparator.comparing(ReconciliationCase::openedAt).reversed())
        .toList();
  }

  @Override
  public synchronized long countOpen() {
    return casesById.values().stream().filter(ReconciliationCase::isOpen).count();
  }

  @Override
  public void appendAction(ReconciliationAction action) {
    if (!casesById.containsKey(action.caseId())) {
      throw new IllegalStateException("Cannot record an action for an unknown case: " + action.caseId());
    }
    actionsByCase.computeIfAbsent(action.caseId(), key -> new ArrayList<>()).add(action);
  }

  @Override
  public synchronized List<ReconciliationAction> actionsFor(UUID caseId) {
    // Stable sort keeps append order for actions sharing one timestamp.
    return actionsByCase.getOrDefault(caseId, List.of()).stream()
        .sorted(Comparator.comparing(ReconciliationAction::occurredAt))
        .toList();
  }
}
