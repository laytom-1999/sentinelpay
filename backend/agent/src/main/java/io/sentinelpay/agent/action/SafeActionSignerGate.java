package io.sentinelpay.agent.action;

import java.time.Instant;
import java.util.Objects;

/** Final model-independent gate immediately before the withdrawal runtime can reach the signer. */
public final class SafeActionSignerGate {
  public void verify(SafeErc20Action action, SafeActionPolicy policy, Instant now) {
    Objects.requireNonNull(action, "Safe action must not be null");
    Objects.requireNonNull(policy, "Safe action policy must not be null");
    Objects.requireNonNull(now, "Current time must not be null");
    boolean approved = action.status() == SafeActionStatus.APPROVED;
    boolean expiredExecutionLease =
        action.status() == SafeActionStatus.EXECUTING
            && action.executionLeaseUntil() != null
            && !now.isBefore(action.executionLeaseUntil());
    if (!approved && !expiredExecutionLease) {
      throw new InvalidSafeActionStateException(
          "Safe action does not have an available execution approval");
    }
    if (!now.isBefore(action.expiresAt())) {
      throw new InvalidSafeActionStateException("Safe action approval has expired");
    }
    if (!policy.version().equals(action.policyVersion())) {
      throw new SafeActionPolicyViolationException(
          "POLICY_VERSION_CHANGED", "Approval policy version is no longer current");
    }
    policy.validatePrepared(action.draft(), action.preparedTransaction());
    String exactHash =
        SafeActionApprovalHash.compute(
            action.id(),
            action.operationId(),
            action.draft(),
            action.preparedTransaction(),
            action.expiresAt(),
            action.policyVersion());
    if (!exactHash.equals(action.approvalPayloadHash())) {
      throw new IllegalArgumentException("Approved safe action payload was mutated");
    }
  }
}
