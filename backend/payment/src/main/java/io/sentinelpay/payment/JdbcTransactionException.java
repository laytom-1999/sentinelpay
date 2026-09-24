package io.sentinelpay.payment;

/** Stable unchecked boundary for failures while acquiring, committing, or rolling back JDBC work. */
public final class JdbcTransactionException extends RuntimeException {
  public JdbcTransactionException(String message, Throwable cause) {
    super(message, cause);
  }
}
