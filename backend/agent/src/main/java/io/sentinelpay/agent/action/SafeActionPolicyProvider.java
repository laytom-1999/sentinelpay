package io.sentinelpay.agent.action;

import java.util.Objects;

@FunctionalInterface
public interface SafeActionPolicyProvider {
  SafeActionPolicy current();

  static SafeActionPolicyProvider fixed(SafeActionPolicy policy) {
    Objects.requireNonNull(policy, "Safe action policy must not be null");
    return () -> policy;
  }
}
