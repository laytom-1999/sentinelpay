package io.sentinelpay.agent.approval;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable approval snapshot. The model can only ever create PENDING_APPROVAL rows; every later
 * move requires a human decision and is recorded on the snapshot.
 */
public record ApprovalRequest(
    UUID id,
    String merchantId,
    ApprovalTargetType targetType,
    UUID targetId,
    ApprovalActionType actionType,
    String reason,
    String requestedBy,
    ApprovalStatus status,
    Instant requestedAt,
    Instant expiresAt,
    Instant decidedAt,
    String decidedBy,
    String decisionNote) {
  public ApprovalRequest {
    Objects.requireNonNull(id, "Approval ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(targetType, "Target type must not be null");
    Objects.requireNonNull(targetId, "Target ID must not be null");
    Objects.requireNonNull(actionType, "Action type must not be null");
    Objects.requireNonNull(reason, "Reason must not be null");
    Objects.requireNonNull(requestedBy, "Requester identity must not be null");
    Objects.requireNonNull(status, "Status must not be null");
    Objects.requireNonNull(requestedAt, "Request time must not be null");
    Objects.requireNonNull(expiresAt, "Expiry time must not be null");
    if (reason.isBlank() || requestedBy.isBlank()) {
      throw new IllegalArgumentException("Approval reason and requester must not be blank");
    }
    if (!expiresAt.isAfter(requestedAt)) {
      throw new IllegalArgumentException("Approval expiry must be after the request time");
    }
    if (status.isTerminal() && (decidedAt == null || decidedBy == null || decidedBy.isBlank())) {
      throw new IllegalArgumentException("A decided approval must record who decided it and when");
    }
    if (status == ApprovalStatus.EXPIRED && decidedAt.isBefore(expiresAt)) {
      throw new IllegalArgumentException("An approval cannot expire before its expiry time");
    }
  }

  public static ApprovalRequest pending(
      UUID id,
      String merchantId,
      ApprovalTargetType targetType,
      UUID targetId,
      ApprovalActionType actionType,
      String reason,
      String requestedBy,
      Instant requestedAt) {
    return pending(
        id,
        merchantId,
        targetType,
        targetId,
        actionType,
        reason,
        requestedBy,
        requestedAt,
        Duration.ofMinutes(15));
  }

  public static ApprovalRequest pending(
      UUID id,
      String merchantId,
      ApprovalTargetType targetType,
      UUID targetId,
      ApprovalActionType actionType,
      String reason,
      String requestedBy,
      Instant requestedAt,
      Duration ttl) {
    Objects.requireNonNull(ttl, "Approval TTL must not be null");
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException("Approval TTL must be positive");
    }
    return new ApprovalRequest(
        id, merchantId, targetType, targetId, actionType, reason, requestedBy,
        ApprovalStatus.PENDING_APPROVAL, requestedAt, requestedAt.plus(ttl), null, null, null);
  }

  public ApprovalRequest decide(ApprovalStatus decision, String decider, Instant decidedTime, String note) {
    Objects.requireNonNull(decision, "Decision must not be null");
    Objects.requireNonNull(decider, "Decider identity must not be null");
    Objects.requireNonNull(decidedTime, "Decision time must not be null");
    if (status != ApprovalStatus.PENDING_APPROVAL) {
      throw new InvalidApprovalTransitionException(status, decision);
    }
    if (decision != ApprovalStatus.APPROVED && decision != ApprovalStatus.REJECTED) {
      throw new InvalidApprovalTransitionException(status, decision);
    }
    requireHumanTransitionTime(decision, decidedTime);
    return new ApprovalRequest(
        id, merchantId, targetType, targetId, actionType, reason, requestedBy,
        decision, requestedAt, expiresAt, decidedTime, decider, note);
  }

  public ApprovalRequest cancel(String decider, Instant decidedTime, String note) {
    Objects.requireNonNull(decider, "Decider identity must not be null");
    Objects.requireNonNull(decidedTime, "Decision time must not be null");
    if (status != ApprovalStatus.PENDING_APPROVAL) {
      throw new InvalidApprovalTransitionException(status, ApprovalStatus.CANCELLED);
    }
    requireHumanTransitionTime(ApprovalStatus.CANCELLED, decidedTime);
    return new ApprovalRequest(
        id, merchantId, targetType, targetId, actionType, reason, requestedBy,
        ApprovalStatus.CANCELLED, requestedAt, expiresAt, decidedTime, decider, note);
  }

  public ApprovalRequest expire(String decider, Instant expiredAt) {
    Objects.requireNonNull(decider, "Expiry actor identity must not be null");
    Objects.requireNonNull(expiredAt, "Expiry transition time must not be null");
    if (status != ApprovalStatus.PENDING_APPROVAL) {
      throw new InvalidApprovalTransitionException(status, ApprovalStatus.EXPIRED);
    }
    if (expiredAt.isBefore(expiresAt)) {
      throw new IllegalArgumentException("Approval expiry transition cannot precede expiresAt");
    }
    return new ApprovalRequest(
        id, merchantId, targetType, targetId, actionType, reason, requestedBy,
        ApprovalStatus.EXPIRED, requestedAt, expiresAt, expiredAt, decider, "Approval TTL elapsed");
  }

  public boolean isExpiredAt(Instant now) {
    Objects.requireNonNull(now, "Current time must not be null");
    return status == ApprovalStatus.PENDING_APPROVAL && !now.isBefore(expiresAt);
  }

  private void requireHumanTransitionTime(ApprovalStatus target, Instant decidedTime) {
    if (decidedTime.isBefore(requestedAt)) {
      throw new IllegalArgumentException("A decision cannot precede the request");
    }
    if (!decidedTime.isBefore(expiresAt)) {
      throw new InvalidApprovalTransitionException(status, target);
    }
  }
}
