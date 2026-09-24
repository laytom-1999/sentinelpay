package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.sentinelpay.domain.model.RequestHash;
import org.junit.jupiter.api.Test;

class IdempotencyPolicyTest {
  @Test
  void replaysAnIdenticalRequestInsteadOfCreatingAnotherPayment() {
    RequestHash hash = RequestHash.sha256OfCanonicalUtf8("{\"amountAtomic\":\"100\"}");

    assertEquals(IdempotencyDecision.REPLAY_ORIGINAL, IdempotencyPolicy.evaluate(hash, hash));
  }

  @Test
  void rejectsTheSameKeyWhenTheCanonicalRequestChanged() {
    RequestHash original = RequestHash.sha256OfCanonicalUtf8("{\"amountAtomic\":\"100\"}");
    RequestHash changed = RequestHash.sha256OfCanonicalUtf8("{\"amountAtomic\":\"101\"}");

    assertEquals(
        IdempotencyDecision.REJECT_KEY_REUSED, IdempotencyPolicy.evaluate(original, changed));
  }
}
