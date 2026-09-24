package io.sentinelpay.agent.approval;

import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;

/**
 * Approval lifecycle service. The copilot may only create PENDING_APPROVAL rows that reference
 * existing resources and approved action types; APPROVER identities decide them. Approval never
 * executes an asset move: it records the decision for a controlled backend follow-up.
 */
public final class ApprovalService {
  public static final String EXPIRY_ACTOR_ID = "system:approval-ttl";
  private static final Duration DEFAULT_TTL = Duration.ofMinutes(15);
  private final ApprovalRequestStore approvals;
  private final PaymentIntentRepository payments;
  private final ReconciliationCaseStore reconciliationCases;
  private final AuthorizationService authorization;
  private final Clock clock;
  private final Duration ttl;

  public ApprovalService(
      ApprovalRequestStore approvals,
      PaymentIntentRepository payments,
      ReconciliationCaseStore reconciliationCases,
      AuthorizationService authorization,
      Clock clock) {
    this(approvals, payments, reconciliationCases, authorization, clock, DEFAULT_TTL);
  }

  public ApprovalService(
      ApprovalRequestStore approvals,
      PaymentIntentRepository payments,
      ReconciliationCaseStore reconciliationCases,
      AuthorizationService authorization,
      Clock clock,
      Duration ttl) {
    this.approvals = Objects.requireNonNull(approvals, "Approval store must not be null");
    this.payments = Objects.requireNonNull(payments, "Payment repository must not be null");
    this.reconciliationCases =
        Objects.requireNonNull(reconciliationCases, "Reconciliation case store must not be null");
    this.authorization = Objects.requireNonNull(authorization, "Authorization service must not be null");
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
    this.ttl = Objects.requireNonNull(ttl, "Approval TTL must not be null");
    if (ttl.isZero() || ttl.isNegative()) {
      throw new IllegalArgumentException("Approval TTL must be positive");
    }
  }

  /** Idempotently creates the pending approval for one target and approved action type. */
  public ApprovalRequest create(
      ActorPrincipal actor,
      ApprovalTargetType targetType,
      UUID targetId,
      ApprovalActionType actionType,
      String reason) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(targetType, "Target type must not be null");
    Objects.requireNonNull(targetId, "Target ID must not be null");
    Objects.requireNonNull(actionType, "Action type must not be null");
    Objects.requireNonNull(reason, "Reason must not be null");
    if (reason.isBlank()) {
      throw new IllegalArgumentException("Approval reason must not be blank");
    }
    String merchantId = soleMerchantScope(actor);
    authorization.authorize(actor, merchantId, AccessAction.USE_AGENT_TOOL);
    requireExistingTarget(merchantId, targetType, targetId);

    Instant now = clock.instant();
    approvals
        .findPendingByTarget(targetType, targetId, actionType)
        .ifPresent(request -> expireIfDue(request, now));

    ApprovalRequest request =
        ApprovalRequest.pending(
            UUID.randomUUID(), merchantId, targetType, targetId, actionType, reason,
            actor.actorId(), now, ttl);
    ApprovalRequest saved = approvals.savePendingIfAbsent(request);
    ApprovalRequest refreshed = expireIfDue(saved, now);
    if (refreshed.status() == ApprovalStatus.PENDING_APPROVAL) {
      return refreshed;
    }
    return approvals.savePendingIfAbsent(
        ApprovalRequest.pending(
            UUID.randomUUID(), merchantId, targetType, targetId, actionType, reason,
            actor.actorId(), clock.instant(), ttl));
  }

  public ApprovalRequest decide(ActorPrincipal actor, UUID approvalId, boolean approved, String note) {
    Instant now = clock.instant();
    ApprovalRequest request = requireForDecision(actor, approvalId, now);
    ApprovalStatus decision = approved ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED;
    if (request.status() != ApprovalStatus.PENDING_APPROVAL) {
      throw new InvalidApprovalTransitionException(request.status(), decision);
    }
    ApprovalRequest decided = request.decide(decision, actor.actorId(), now, note);
    return saveTransition(decided);
  }

  public ApprovalRequest cancel(ActorPrincipal actor, UUID approvalId, String note) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(approvalId, "Approval ID must not be null");
    ApprovalRequest request =
        approvals
            .findById(approvalId)
            .orElseThrow(() -> new AgentToolException("NOT_FOUND", "Approval request was not found"));
    authorization.authorize(actor, request.merchantId(), AccessAction.READ_PAYMENT);
    if (!actor.actorId().equals(request.requestedBy())
        && !actor.hasRole(ActorRole.OPS_OPERATOR)
        && !actor.hasRole(ActorRole.ADMIN)) {
      throw new AgentToolException("ACCESS_DENIED", "Only the requester or an operator can cancel");
    }
    Instant now = clock.instant();
    request = expireIfDue(request, now);
    if (request.status() != ApprovalStatus.PENDING_APPROVAL) {
      throw new InvalidApprovalTransitionException(request.status(), ApprovalStatus.CANCELLED);
    }
    return saveTransition(request.cancel(actor.actorId(), now, note));
  }

  public Optional<ApprovalRequest> find(ActorPrincipal actor, UUID approvalId) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(approvalId, "Approval ID must not be null");
    Optional<ApprovalRequest> request = approvals.findById(approvalId);
    request.ifPresent(
        value -> authorization.authorize(actor, value.merchantId(), AccessAction.READ_PAYMENT));
    return request.map(value -> expireIfDue(value, clock.instant()));
  }

  public List<ApprovalRequest> findByMerchantId(ActorPrincipal actor, String merchantId) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    authorization.authorize(actor, merchantId, AccessAction.READ_PAYMENT);
    Instant now = clock.instant();
    return approvals.findByMerchantId(merchantId).stream()
        .map(request -> expireIfDue(request, now))
        .toList();
  }

  /** Expires at most {@code limit} due rows; intended for the bounded scheduled sweep. */
  public int expirePending(int limit) {
    if (limit <= 0) {
      throw new IllegalArgumentException("Expiry batch limit must be positive");
    }
    Instant now = clock.instant();
    int expired = 0;
    for (ApprovalRequest request : approvals.findPendingExpiredBy(now, limit)) {
      ApprovalRequest transition = request.expire(EXPIRY_ACTOR_ID, now);
      if (approvals.saveIfPending(transition)) {
        expired++;
      }
    }
    return expired;
  }

  private ApprovalRequest requireForDecision(ActorPrincipal actor, UUID approvalId, Instant now) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(approvalId, "Approval ID must not be null");
    ApprovalRequest request =
        approvals
            .findById(approvalId)
            .orElseThrow(() -> new AgentToolException("NOT_FOUND", "Approval request was not found"));
    authorization.authorize(actor, request.merchantId(), AccessAction.APPROVE_PAYMENT_ACTION);
    return expireIfDue(request, now);
  }

  private ApprovalRequest saveTransition(ApprovalRequest transition) {
    if (approvals.saveIfPending(transition)) {
      return transition;
    }
    ApprovalRequest current =
        approvals
            .findById(transition.id())
            .orElseThrow(() -> new AgentToolException("NOT_FOUND", "Approval request was not found"));
    throw new InvalidApprovalTransitionException(current.status(), transition.status());
  }

  private ApprovalRequest expireIfDue(ApprovalRequest request, Instant now) {
    if (!request.isExpiredAt(now)) {
      return request;
    }
    ApprovalRequest expired = request.expire(EXPIRY_ACTOR_ID, now);
    if (approvals.saveIfPending(expired)) {
      return expired;
    }
    return approvals.findById(request.id()).orElse(expired);
  }

  private void requireExistingTarget(String merchantId, ApprovalTargetType targetType, UUID targetId) {
    boolean exists =
        switch (targetType) {
          case PAYMENT -> payments.findByMerchantIdAndId(merchantId, targetId).isPresent();
          case CASE ->
              reconciliationCases
                  .findById(targetId)
                  .map(reconciliationCase -> reconciliationCase.merchantId().value().equals(merchantId))
                  .orElse(false);
        };
    if (!exists) {
      throw new AgentToolException("NOT_FOUND", "Approval target does not exist in this merchant scope");
    }
  }

  private static String soleMerchantScope(ActorPrincipal actor) {
    List<String> scopes = actor.merchantScopes().stream().filter(scope -> !scope.equals("*")).toList();
    if (scopes.size() != 1) {
      throw new AgentToolException("INVALID_SCOPE", "A single merchant scope is required");
    }
    return scopes.getFirst();
  }
}
