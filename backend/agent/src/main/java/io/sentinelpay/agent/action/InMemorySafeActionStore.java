package io.sentinelpay.agent.action;

import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.payment.IdempotencyKeyReusedException;
import java.math.BigInteger;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Synchronized reference store with the same compare-and-set semantics as the JDBC adapter. */
public final class InMemorySafeActionStore implements SafeActionStore {
  private final Map<UUID, SafeErc20Action> actions = new HashMap<>();
  private final Map<String, UUID> idempotency = new HashMap<>();

  @Override
  public synchronized SafeActionReservation reserveBuilding(
      SafeErc20Action candidate, BigInteger cumulativeAmountCap) {
    Objects.requireNonNull(candidate, "Candidate must not be null");
    Objects.requireNonNull(cumulativeAmountCap, "Cumulative amount cap must not be null");
    String key = key(candidate.draft().merchantId(), candidate.idempotencyKey());
    UUID existingId = idempotency.get(key);
    if (existingId != null) {
      SafeErc20Action existing = actions.get(existingId);
      if (!existing.requestHash().equals(candidate.requestHash())) {
        throw new IdempotencyKeyReusedException();
      }
      return new SafeActionReservation(existing, false);
    }
    BigInteger reserved =
        actions.values().stream()
            .filter(
                action ->
                    action.draft().merchantId().equals(candidate.draft().merchantId())
                        && action.draft().tokenAddress().equals(candidate.draft().tokenAddress())
                        && action.policyVersion().equals(candidate.policyVersion()))
            .map(action -> action.draft().amount().asBigInteger())
            .reduce(BigInteger.ZERO, BigInteger::add);
    if (reserved.add(candidate.draft().amount().asBigInteger()).compareTo(cumulativeAmountCap) > 0) {
      throw new SafeActionPolicyViolationException(
          "CUMULATIVE_AMOUNT_CAP_EXCEEDED",
          "Safe action amount exceeds the cumulative policy cap");
    }
    actions.put(candidate.id(), candidate);
    idempotency.put(key, candidate.id());
    return new SafeActionReservation(candidate, true);
  }

  @Override
  public synchronized Optional<SafeErc20Action> find(UUID actionId) {
    return Optional.ofNullable(actions.get(actionId));
  }

  @Override
  public synchronized Optional<SafeErc20Action> findByIdempotencyKey(
      MerchantId merchantId, IdempotencyKey idempotencyKey) {
    return Optional.ofNullable(idempotency.get(key(merchantId, idempotencyKey)))
        .map(actions::get);
  }

  @Override
  public synchronized SafeErc20Action saveReady(SafeErc20Action ready) {
    SafeErc20Action current = required(ready.id());
    if (current.status() != SafeActionStatus.BUILDING
        || ready.status() != SafeActionStatus.PENDING_APPROVAL
        || ready.version() != current.version() + 1) {
      throw new InvalidSafeActionStateException(
          "Safe action ready transition lost its compare-and-set race");
    }
    actions.put(ready.id(), ready);
    return ready;
  }

  @Override
  public synchronized SafeErc20Action approve(
      UUID actionId, String expectedApprovalHash, String approverId, Instant now) {
    SafeErc20Action current = required(actionId);
    if (current.status() == SafeActionStatus.APPROVED
        && Objects.equals(current.approvedBy(), approverId)
        && Objects.equals(current.approvalPayloadHash(), expectedApprovalHash)) {
      return current;
    }
    if (current.status() != SafeActionStatus.PENDING_APPROVAL) {
      throw new InvalidSafeActionStateException("Safe action is not pending approval");
    }
    if (!current.approvalPayloadHash().equals(expectedApprovalHash)) {
      throw new IllegalArgumentException("Approval payload hash mismatch");
    }
    if (!now.isBefore(current.expiresAt())) {
      SafeErc20Action expired = current.expired(now);
      actions.put(actionId, expired);
      throw new InvalidSafeActionStateException("Safe action approval has expired");
    }
    SafeErc20Action approved = current.approve(approverId, now);
    actions.put(actionId, approved);
    return approved;
  }

  @Override
  public synchronized Optional<SafeErc20Action> acquireExecution(
      UUID actionId, String executorId, Instant now, Instant leaseUntil) {
    SafeErc20Action current = required(actionId);
    if (current.status() == SafeActionStatus.EXECUTED) {
      return Optional.empty();
    }
    if (current.status() == SafeActionStatus.EXECUTING
        && current.executionLeaseUntil() != null
        && now.isBefore(current.executionLeaseUntil())) {
      return Optional.empty();
    }
    SafeErc20Action executing =
        current.beginExecution(executorId, UUID.randomUUID(), leaseUntil, now);
    actions.put(actionId, executing);
    return Optional.of(executing);
  }

  @Override
  public synchronized SafeErc20Action saveOutcome(SafeErc20Action outcome) {
    SafeErc20Action current = required(outcome.id());
    boolean preparationFailure =
        current.status() == SafeActionStatus.BUILDING
            && outcome.status() == SafeActionStatus.FAILED;
    boolean executionOutcome =
        current.status() == SafeActionStatus.EXECUTING
            && (outcome.status() == SafeActionStatus.EXECUTED
                || outcome.status() == SafeActionStatus.FAILED)
            && Objects.equals(current.executionToken(), outcome.executionToken());
    if ((!preparationFailure && !executionOutcome)
        || outcome.version() != current.version() + 1) {
      throw new InvalidSafeActionStateException(
          "Safe action outcome lost its execution lease");
    }
    actions.put(outcome.id(), outcome);
    return outcome;
  }

  private SafeErc20Action required(UUID id) {
    SafeErc20Action action = actions.get(id);
    if (action == null) {
      throw new IllegalArgumentException("Unknown safe action");
    }
    return action;
  }

  private static String key(MerchantId merchantId, IdempotencyKey idempotencyKey) {
    return merchantId.value() + "|" + idempotencyKey.value();
  }
}
