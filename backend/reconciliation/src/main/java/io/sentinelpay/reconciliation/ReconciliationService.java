package io.sentinelpay.reconciliation;

import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.payment.OutboxRecorder;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.TransactionRunner;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Opens and moves reconciliation cases. Cases are the auditable surface for every uncertain or
 * failed payment path; no case action ever resubmits a transaction or moves an asset.
 */
public final class ReconciliationService {
  private final ReconciliationCaseStore cases;
  private final PaymentIntentRepository payments;
  private final AuthorizationService authorization;
  private final OutboxRecorder outboxRecorder;
  private final TransactionRunner transactionRunner;
  private final Clock clock;

  public ReconciliationService(
      ReconciliationCaseStore cases,
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      OutboxRecorder outboxRecorder,
      Clock clock) {
    this(cases, payments, authorization, outboxRecorder, TransactionRunner.direct(), clock);
  }

  public ReconciliationService(
      ReconciliationCaseStore cases,
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      OutboxRecorder outboxRecorder,
      TransactionRunner transactionRunner,
      Clock clock) {
    this.cases = Objects.requireNonNull(cases, "Case store must not be null");
    this.payments = Objects.requireNonNull(payments, "Payment repository must not be null");
    this.authorization = Objects.requireNonNull(authorization, "Authorization service must not be null");
    this.outboxRecorder = Objects.requireNonNull(outboxRecorder, "Outbox recorder must not be null");
    this.transactionRunner =
        Objects.requireNonNull(transactionRunner, "Transaction runner must not be null");
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  /** Idempotently opens the single open case for a payment. Empty when the payment is unknown. */
  public Optional<ReconciliationCase> open(
      ActorPrincipal actor,
      MerchantId merchantId,
      PaymentId paymentId,
      ReconciliationReason reason,
      String evidence) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(paymentId, "Payment ID must not be null");
    Objects.requireNonNull(reason, "Reason must not be null");
    Objects.requireNonNull(evidence, "Evidence must not be null");
    authorization.authorize(actor, merchantId.value(), AccessAction.OPEN_RECONCILIATION_CASE);
    return transactionRunner.required(
        () -> openWithinTransaction(actor, merchantId, paymentId, reason, evidence));
  }

  private Optional<ReconciliationCase> openWithinTransaction(
      ActorPrincipal actor,
      MerchantId merchantId,
      PaymentId paymentId,
      ReconciliationReason reason,
      String evidence) {
    Optional<PaymentIntent> payment = payments.findByMerchantIdAndId(merchantId.value(), paymentId.value());
    if (payment.isEmpty()) {
      return Optional.empty();
    }
    Optional<ReconciliationCase> existing = cases.findOpenByPaymentId(paymentId.value());
    if (existing.isPresent()) {
      return existing;
    }
    ReconciliationCase opened =
        ReconciliationCase.open(
            UUID.randomUUID(), paymentId, merchantId, reason, evidence, actor.actorId(), clock.instant());
    cases.save(opened);
    transitionPaymentIfAllowed(payment.get(), actor);
    return Optional.of(opened);
  }

  public Optional<ReconciliationCase> find(ActorPrincipal actor, UUID caseId) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(caseId, "Case ID must not be null");
    Optional<ReconciliationCase> reconciliationCase = cases.findById(caseId);
    reconciliationCase.ifPresent(
        value -> authorization.authorize(actor, value.merchantId().value(), AccessAction.READ_PAYMENT));
    return reconciliationCase;
  }

  /** Merchant-scoped case listing for operational consoles, newest first. */
  public List<ReconciliationCase> findByMerchantId(ActorPrincipal actor, MerchantId merchantId) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    authorization.authorize(actor, merchantId.value(), AccessAction.READ_PAYMENT);
    return cases.findByMerchantId(merchantId.value());
  }

  /** Returns the single open case for a payment when one exists. */
  public Optional<ReconciliationCase> findOpenByPaymentId(
      ActorPrincipal actor, MerchantId merchantId, PaymentId paymentId) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(paymentId, "Payment ID must not be null");
    authorization.authorize(actor, merchantId.value(), AccessAction.READ_PAYMENT);
    return cases.findOpenByPaymentId(paymentId.value());
  }

  public List<ReconciliationAction> actionsFor(ActorPrincipal actor, UUID caseId) {
    ReconciliationCase reconciliationCase = find(actor, caseId).orElse(null);
    if (reconciliationCase == null) {
      return List.of();
    }
    return cases.actionsFor(caseId);
  }

  /** Applies one audited action and, on RESOLVED, closes the payment's reconciliation state. */
  public ReconciliationCase applyAction(
      ActorPrincipal actor, UUID caseId, ReconciliationCaseStatus target, String note) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(caseId, "Case ID must not be null");
    Objects.requireNonNull(target, "Target status must not be null");
    if (target == ReconciliationCaseStatus.OPEN) {
      throw new IllegalArgumentException("A case cannot be moved back to OPEN");
    }
    return transactionRunner.required(() -> applyActionWithinTransaction(actor, caseId, target, note));
  }

  private ReconciliationCase applyActionWithinTransaction(
      ActorPrincipal actor, UUID caseId, ReconciliationCaseStatus target, String note) {
    ReconciliationCase current = cases.findById(caseId).orElse(null);
    if (current == null) {
      throw new IllegalArgumentException("Reconciliation case not found: " + caseId);
    }
    authorization.authorize(actor, current.merchantId().value(), AccessAction.RECORD_RECONCILIATION_ACTION);
    ReconciliationCase updated = current.apply(target, clock.instant());
    cases.save(updated);
    cases.appendAction(
        new ReconciliationAction(UUID.randomUUID(), caseId, target, actor.actorId(), note, clock.instant()));
    if (target == ReconciliationCaseStatus.RESOLVED) {
      resolvePayment(current, actor);
    }
    return updated;
  }

  private void transitionPaymentIfAllowed(PaymentIntent payment, ActorPrincipal actor) {
    if (!ReconciliationRules.mayRequireReconciliation(payment.status())) {
      return;
    }
    payment.transitionTo(PaymentStatus.RECONCILIATION_REQUIRED, actor.actorType(), clock.instant());
    payments.save(payment);
    outboxRecorder.record(payment, OutboxEventType.PAYMENT_REQUIRES_RECONCILIATION_V1, clock.instant());
  }

  private void resolvePayment(ReconciliationCase reconciliationCase, ActorPrincipal actor) {
    if (reconciliationCase.paymentId() == null) {
      return;
    }
    payments
        .findByMerchantIdAndId(
            reconciliationCase.merchantId().value(), reconciliationCase.paymentId().value())
        .filter(payment -> payment.status() == PaymentStatus.RECONCILIATION_REQUIRED)
        .ifPresent(
            payment -> {
              payment.transitionTo(PaymentStatus.MANUALLY_RESOLVED, actor.actorType(), clock.instant());
              payments.save(payment);
            });
  }
}
