package io.sentinelpay.payment;

import io.sentinelpay.domain.model.RequestHash;
import java.util.Objects;

/** Pure policy. Database unique constraints remain the final concurrency safeguard. */
public final class IdempotencyPolicy {
  private IdempotencyPolicy() {}

  public static IdempotencyDecision evaluate(RequestHash storedRequestHash, RequestHash incomingRequestHash) {
    Objects.requireNonNull(storedRequestHash, "storedRequestHash must not be null");
    Objects.requireNonNull(incomingRequestHash, "incomingRequestHash must not be null");
    return storedRequestHash.equals(incomingRequestHash)
        ? IdempotencyDecision.REPLAY_ORIGINAL
        : IdempotencyDecision.REJECT_KEY_REUSED;
  }
}
