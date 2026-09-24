package io.sentinelpay.payment;

/** Wraps an unavailable or malformed payment persistence operation without exposing database details. */
public final class PaymentPersistenceException extends RuntimeException {
  public PaymentPersistenceException(String message, Throwable cause) {
    super(message, cause);
  }
}
