package io.sentinelpay.agent.action;

import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Draft -> policy -> exact simulation -> human approval -> one-time signer-gate workflow. */
public final class SafeErc20ActionService {
  private final AuthorizationService authorization;
  private final SafeActionStore store;
  private final SafeActionPolicyProvider policies;
  private final SafeActionWithdrawalPort withdrawals;
  private final SafeActionSignerGate signerGate;
  private final Clock clock;

  public SafeErc20ActionService(
      AuthorizationService authorization,
      SafeActionStore store,
      SafeActionPolicyProvider policies,
      SafeActionWithdrawalPort withdrawals,
      Clock clock) {
    this.authorization = Objects.requireNonNull(authorization, "Authorization must not be null");
    this.store = Objects.requireNonNull(store, "Safe action store must not be null");
    this.policies = Objects.requireNonNull(policies, "Policy provider must not be null");
    this.withdrawals = Objects.requireNonNull(withdrawals, "Withdrawal port must not be null");
    this.signerGate = new SafeActionSignerGate();
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  public SafeErc20Action draft(
      ActorPrincipal actor, IdempotencyKey idempotencyKey, SafeErc20TransferDraft draft) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(idempotencyKey, "Idempotency key must not be null");
    Objects.requireNonNull(draft, "Draft must not be null");
    authorization.authorize(actor, draft.merchantId().value(), AccessAction.DRAFT_SAFE_ACTION);
    SafeActionPolicy policy = policies.current();
    policy.validateDraft(draft);
    Instant now = clock.instant();
    RequestHash requestHash = RequestHash.sha256OfCanonicalUtf8(canonicalDraft(draft));
    SafeErc20Action building =
        SafeErc20Action.building(
            UUID.randomUUID(), idempotencyKey, requestHash, draft, policy.version(), now);
    SafeActionReservation reservation =
        store.reserveBuilding(building, policy.maxCumulativeAmountAtomic());
    if (!reservation.created()) {
      return reservation.action();
    }
    PreparedSafeWithdrawal prepared = null;
    try {
      IdempotencyKey withdrawalKey =
          new IdempotencyKey("safe-action:" + reservation.action().id());
      prepared = withdrawals.prepare(actor, withdrawalKey, draft);
      policy.validatePrepared(draft, prepared.prepared().transaction());
      Instant expiresAt = clock.instant().plus(policy.approvalTtl());
      SafeErc20Action ready =
          reservation
              .action()
              .ready(
                  prepared.withdrawalId(),
                  prepared.prepared().operation().id(),
                  prepared.prepared().transaction(),
                  prepared.simulation(),
                  expiresAt,
                  clock.instant());
      return store.saveReady(ready);
    } catch (RuntimeException failure) {
      if (prepared != null) {
        withdrawals.release(
            actor, draft, prepared.withdrawalId(), failureCode(failure));
      }
      store.saveOutcome(reservation.action().failed(failureCode(failure), clock.instant()));
      throw failure;
    }
  }

  public Optional<SafeErc20Action> find(
      ActorPrincipal actor, MerchantId merchantId, UUID actionId) {
    authorization.authorize(actor, merchantId.value(), AccessAction.READ_FUNDS);
    return store.find(actionId).filter(action -> action.draft().merchantId().equals(merchantId));
  }

  public SafeErc20Action approve(
      ActorPrincipal actor,
      MerchantId merchantId,
      UUID actionId,
      String expectedApprovalPayloadHash) {
    authorization.authorize(actor, merchantId.value(), AccessAction.APPROVE_SAFE_ACTION);
    SafeErc20Action action = required(merchantId, actionId);
    if (!action.approvalPayloadHash().equals(expectedApprovalPayloadHash)) {
      throw new IllegalArgumentException("Approval payload hash mismatch");
    }
    return store.approve(actionId, expectedApprovalPayloadHash, actor.actorId(), clock.instant());
  }

  public SafeErc20Action execute(
      ActorPrincipal actor, MerchantId merchantId, UUID actionId) {
    authorization.authorize(actor, merchantId.value(), AccessAction.EXECUTE_SAFE_ACTION);
    SafeErc20Action approved = required(merchantId, actionId);
    if (approved.status() == SafeActionStatus.EXECUTED) {
      return approved;
    }
    SafeActionPolicy policy = policies.current();
    signerGate.verify(approved, policy, clock.instant());
    Optional<SafeErc20Action> lease =
        store.acquireExecution(
            actionId,
            actor.actorId(),
            clock.instant(),
            clock.instant().plus(policy.executionLease()));
    if (lease.isEmpty()) {
      SafeErc20Action current = required(merchantId, actionId);
      if (current.status() == SafeActionStatus.EXECUTED) {
        return current;
      }
      throw new InvalidSafeActionStateException("Safe action execution is already claimed");
    }
    SafeErc20Action executing = lease.orElseThrow();
    try {
      SafeActionWithdrawalOutcome outcome =
          withdrawals.execute(
              actor,
              executing.draft(),
              executing.withdrawalId(),
              executing.operationId(),
              executing.preparedTransaction().unsignedPayloadHash());
      return store.saveOutcome(
          executing.executed(outcome.outcome(), outcome.transactionHash(), clock.instant()));
    } catch (RuntimeException failure) {
      store.saveOutcome(executing.failed(failureCode(failure), clock.instant()));
      throw failure;
    }
  }

  private SafeErc20Action required(MerchantId merchantId, UUID actionId) {
    return store
        .find(actionId)
        .filter(action -> action.draft().merchantId().equals(merchantId))
        .orElseThrow(SafeActionNotFoundException::new);
  }

  private static String canonicalDraft(SafeErc20TransferDraft draft) {
    return String.join(
        "|",
        "ERC20_TRANSFER",
        draft.merchantId().value(),
        Long.toString(draft.chainId().value()),
        draft.signerAddress().canonical(),
        draft.tokenAddress().canonical(),
        draft.recipient().canonical(),
        draft.amount().value());
  }

  private static String failureCode(RuntimeException failure) {
    if (failure instanceof SafeActionPolicyViolationException policyFailure) {
      return policyFailure.code();
    }
    if (failure instanceof io.sentinelpay.chain.gateway.ChainGatewayException chainFailure) {
      return chainFailure.code();
    }
    return "SAFE_ACTION_FAILED";
  }
}
