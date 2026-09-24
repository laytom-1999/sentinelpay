package io.sentinelpay.reconciliation;

import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable case snapshot; state moves produce a new snapshot plus an audited action. */
public record ReconciliationCase(
    UUID id,
    PaymentId paymentId,
    UUID withdrawalId,
    MerchantId merchantId,
    ReconciliationReason reason,
    ReconciliationCaseStatus status,
    String evidence,
    String openedBy,
    Instant openedAt,
    Instant updatedAt) {
  public ReconciliationCase {
    Objects.requireNonNull(id, "Case ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(reason, "Reason must not be null");
    Objects.requireNonNull(status, "Status must not be null");
    Objects.requireNonNull(evidence, "Evidence must not be null");
    Objects.requireNonNull(openedBy, "Opener identity must not be null");
    Objects.requireNonNull(openedAt, "Opened time must not be null");
    Objects.requireNonNull(updatedAt, "Updated time must not be null");
    if (evidence.isBlank() || openedBy.isBlank()) {
      throw new IllegalArgumentException("Case evidence and opener identity must not be blank");
    }
    if ((paymentId == null) == (withdrawalId == null)) {
      throw new IllegalArgumentException(
          "A reconciliation case must reference exactly one payment or withdrawal");
    }
  }

  public ReconciliationCase(
      UUID id,
      PaymentId paymentId,
      MerchantId merchantId,
      ReconciliationReason reason,
      ReconciliationCaseStatus status,
      String evidence,
      String openedBy,
      Instant openedAt,
      Instant updatedAt) {
    this(
        id,
        paymentId,
        null,
        merchantId,
        reason,
        status,
        evidence,
        openedBy,
        openedAt,
        updatedAt);
  }

  public static ReconciliationCase open(
      UUID id,
      PaymentId paymentId,
      MerchantId merchantId,
      ReconciliationReason reason,
      String evidence,
      String openedBy,
      Instant occurredAt) {
    return new ReconciliationCase(
        id,
        paymentId,
        null,
        merchantId,
        reason,
        ReconciliationCaseStatus.OPEN,
        evidence,
        openedBy,
        occurredAt,
        occurredAt);
  }

  public static ReconciliationCase openWithdrawal(
      UUID id,
      UUID withdrawalId,
      MerchantId merchantId,
      ReconciliationReason reason,
      String evidence,
      String openedBy,
      Instant occurredAt) {
    return new ReconciliationCase(
        id,
        null,
        withdrawalId,
        merchantId,
        reason,
        ReconciliationCaseStatus.OPEN,
        evidence,
        openedBy,
        occurredAt,
        occurredAt);
  }

  public boolean isOpen() {
    return status != ReconciliationCaseStatus.RESOLVED;
  }

  public ReconciliationCase apply(ReconciliationCaseStatus target, Instant occurredAt) {
    Objects.requireNonNull(target, "Target status must not be null");
    Objects.requireNonNull(occurredAt, "Transition time must not be null");
    if (!status.canTransitionTo(target)) {
      throw new InvalidReconciliationTransitionException(status, target);
    }
    if (occurredAt.isBefore(updatedAt)) {
      throw new IllegalArgumentException("Case transitions must not move backwards in time");
    }
    return new ReconciliationCase(
        id,
        paymentId,
        withdrawalId,
        merchantId,
        reason,
        target,
        evidence,
        openedBy,
        openedAt,
        occurredAt);
  }
}
