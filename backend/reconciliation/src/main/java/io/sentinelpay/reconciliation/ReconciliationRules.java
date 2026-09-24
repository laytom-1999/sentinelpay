package io.sentinelpay.reconciliation;

import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.chain.transaction.ChainTransactionStatus;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Pure evaluation rules that name why a payment needs human follow-up. Rules never mutate state;
 * the service decides what an opened case implies for the payment state machine.
 */
public final class ReconciliationRules {
  private ReconciliationRules() {}

  public static Optional<ReconciliationReason> evaluate(
      PaymentIntent payment,
      Optional<ChainTransaction> transaction,
      Optional<ChainTransferEvidence> evidence) {
    Objects.requireNonNull(payment, "Payment must not be null");
    Objects.requireNonNull(transaction, "Transaction evidence holder must not be null");
    Objects.requireNonNull(evidence, "Chain evidence holder must not be null");
    if (evidence.isPresent() && !matchesPayment(payment, evidence.get())) {
      return Optional.of(ReconciliationReason.AMOUNT_OR_RECIPIENT_MISMATCH);
    }
    return switch (payment.status()) {
      case SUBMISSION_FAILED -> Optional.of(ReconciliationReason.SUBMISSION_FAILED);
      case BROADCAST_UNKNOWN -> Optional.of(ReconciliationReason.BROADCAST_UNKNOWN);
      case EXPIRED -> Optional.of(receiptReason(transaction));
      case REORGED -> Optional.of(ReconciliationReason.REORG_NO_REPLACEMENT);
      default -> Optional.empty();
    };
  }

  private static boolean matchesPayment(PaymentIntent payment, ChainTransferEvidence evidence) {
    return evidence.amount().equals(payment.amount())
        && evidence.recipient().canonical().equals(payment.recipient().canonical());
  }

  private static ReconciliationReason receiptReason(Optional<ChainTransaction> transaction) {
    return transaction
        .filter(value -> value.status() == ChainTransactionStatus.REVERTED)
        .map(value -> ReconciliationReason.RECEIPT_REVERT)
        .orElse(ReconciliationReason.RECEIPT_TIMEOUT);
  }

  /** Candidates a scan produced elsewhere; scanning sources stay out of this module. */
  public record Candidate(
      PaymentIntent payment,
      Optional<ChainTransaction> transaction,
      Optional<ChainTransferEvidence> evidence) {
    public Candidate {
      Objects.requireNonNull(payment, "Payment must not be null");
      Objects.requireNonNull(transaction, "Transaction evidence holder must not be null");
      Objects.requireNonNull(evidence, "Chain evidence holder must not be null");
    }
  }

  /** Returns candidates that require a case, preserving scan order. */
  public static List<Candidate> suspects(Collection<Candidate> candidates) {
    Objects.requireNonNull(candidates, "Candidates must not be null");
    return candidates.stream()
        .filter(candidate ->
            evaluate(candidate.payment(), candidate.transaction(), candidate.evidence()).isPresent())
        .toList();
  }

  /** Payment statuses from which the state machine may enter RECONCILIATION_REQUIRED. */
  public static boolean mayRequireReconciliation(PaymentStatus status) {
    return status == PaymentStatus.SUBMISSION_FAILED
        || status == PaymentStatus.BROADCAST_UNKNOWN
        || status == PaymentStatus.EXPIRED
        || status == PaymentStatus.REORGED;
  }
}
