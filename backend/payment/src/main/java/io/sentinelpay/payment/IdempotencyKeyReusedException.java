package io.sentinelpay.payment;

/** A merchant reused one idempotency key for a different canonical payment request. */
public final class IdempotencyKeyReusedException extends RuntimeException {
  public IdempotencyKeyReusedException() {
    super("Idempotency key was previously used for a different payment request");
  }
}
