package io.sentinelpay.agent.approval;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Approval persistence port; the PostgreSQL adapter arrives with the persistence work. */
public interface ApprovalRequestStore {
  /** Atomically returns the existing matching pending request or persists and returns this one. */
  ApprovalRequest savePendingIfAbsent(ApprovalRequest request);

  void save(ApprovalRequest request);

  /** Atomically persists a terminal transition only while the current row remains pending. */
  boolean saveIfPending(ApprovalRequest request);

  Optional<ApprovalRequest> findById(UUID id);

  Optional<ApprovalRequest> findPendingByTarget(
      ApprovalTargetType targetType, UUID targetId, ApprovalActionType actionType);

  List<ApprovalRequest> findByMerchantId(String merchantId);

  /** Returns a bounded deterministic batch for domain-driven expiry transitions. */
  List<ApprovalRequest> findPendingExpiredBy(Instant cutoff, int limit);
}
