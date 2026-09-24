package io.sentinelpay.payment;

/** The only two legal outcomes for a duplicate merchant-scoped idempotency key. */
public enum IdempotencyDecision {
  REPLAY_ORIGINAL,
  REJECT_KEY_REUSED
}
