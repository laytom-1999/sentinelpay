package io.sentinelpay.agent.approval;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Local process adapter used until the PostgreSQL approval adapter is introduced. */
public final class InMemoryApprovalRequestStore implements ApprovalRequestStore {
  private final ConcurrentHashMap<UUID, ApprovalRequest> requestsById = new ConcurrentHashMap<>();

  @Override
  public synchronized ApprovalRequest savePendingIfAbsent(ApprovalRequest request) {
    if (request.status() != ApprovalStatus.PENDING_APPROVAL) {
      throw new IllegalArgumentException("Only pending approval requests can use create-if-absent");
    }
    Optional<ApprovalRequest> pending =
        findPendingByTarget(request.targetType(), request.targetId(), request.actionType());
    if (pending.isPresent()) {
      return pending.get();
    }
    requestsById.put(request.id(), request);
    return request;
  }

  @Override
  public void save(ApprovalRequest request) {
    requestsById.put(request.id(), request);
  }

  @Override
  public synchronized boolean saveIfPending(ApprovalRequest request) {
    if (!request.status().isTerminal()) {
      throw new IllegalArgumentException("Conditional approval transition must be terminal");
    }
    ApprovalRequest current = requestsById.get(request.id());
    if (current == null || current.status() != ApprovalStatus.PENDING_APPROVAL) {
      return false;
    }
    requestsById.put(request.id(), request);
    return true;
  }

  @Override
  public Optional<ApprovalRequest> findById(UUID id) {
    return Optional.ofNullable(requestsById.get(id));
  }

  @Override
  public Optional<ApprovalRequest> findPendingByTarget(
      ApprovalTargetType targetType, UUID targetId, ApprovalActionType actionType) {
    return requestsById.values().stream()
        .filter(request -> request.status() == ApprovalStatus.PENDING_APPROVAL)
        .filter(request -> request.targetType() == targetType)
        .filter(request -> request.targetId().equals(targetId))
        .filter(request -> request.actionType() == actionType)
        .findFirst();
  }

  @Override
  public List<ApprovalRequest> findByMerchantId(String merchantId) {
    return requestsById.values().stream()
        .filter(request -> request.merchantId().equals(merchantId))
        .sorted(Comparator.comparing(ApprovalRequest::requestedAt).reversed())
        .toList();
  }

  @Override
  public List<ApprovalRequest> findPendingExpiredBy(Instant cutoff, int limit) {
    if (limit <= 0) {
      throw new IllegalArgumentException("Expiry batch limit must be positive");
    }
    return requestsById.values().stream()
        .filter(request -> request.status() == ApprovalStatus.PENDING_APPROVAL)
        .filter(request -> !request.expiresAt().isAfter(cutoff))
        .sorted(Comparator.comparing(ApprovalRequest::expiresAt).thenComparing(ApprovalRequest::id))
        .limit(limit)
        .toList();
  }
}
