package io.sentinelpay.agent.action;

import java.util.Objects;

public record SafeActionWithdrawalOutcome(String outcome, String transactionHash) {
  public SafeActionWithdrawalOutcome {
    Objects.requireNonNull(outcome, "Withdrawal outcome must not be null");
    if (outcome.isBlank()) {
      throw new IllegalArgumentException("Withdrawal outcome must not be blank");
    }
  }
}
