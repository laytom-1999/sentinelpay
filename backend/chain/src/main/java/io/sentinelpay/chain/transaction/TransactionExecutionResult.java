package io.sentinelpay.chain.transaction;

import java.util.Objects;

public record TransactionExecutionResult(
    TransactionOperation operation, TransactionAttempt attempt, Outcome outcome) {
  public TransactionExecutionResult {
    Objects.requireNonNull(operation, "Operation must not be null");
    Objects.requireNonNull(attempt, "Attempt must not be null");
    Objects.requireNonNull(outcome, "Outcome must not be null");
  }

  public enum Outcome {
    BROADCAST_ACCEPTED,
    BROADCAST_UNKNOWN,
    CONFIRMED,
    FINALIZED
  }
}
