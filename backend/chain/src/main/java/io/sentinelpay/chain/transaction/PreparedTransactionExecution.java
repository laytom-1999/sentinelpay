package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.PreparedTransaction;
import java.util.Objects;

/** Durable unsigned transaction evidence produced before any signing side effect. */
public record PreparedTransactionExecution(
    TransactionOperation operation,
    TransactionAttempt attempt,
    PreparedTransaction transaction) {

  public PreparedTransactionExecution {
    Objects.requireNonNull(operation, "Transaction operation must not be null");
    Objects.requireNonNull(attempt, "Transaction attempt must not be null");
    Objects.requireNonNull(transaction, "Prepared transaction must not be null");
    if (attempt.status() != TransactionAttemptStatus.PREPARED) {
      throw new IllegalArgumentException("Prepared execution requires a prepared attempt");
    }
    if (!attempt.unsignedPayloadHash().equals(transaction.unsignedPayloadHash())) {
      throw new IllegalArgumentException("Prepared transaction evidence does not match attempt");
    }
  }
}
