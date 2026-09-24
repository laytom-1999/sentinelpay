package io.sentinelpay.agent.action;

import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Atomic persistence boundary for caps, approval decisions, and one-time execution leases. */
public interface SafeActionStore {
  SafeActionReservation reserveBuilding(
      SafeErc20Action candidate, BigInteger cumulativeAmountCap);

  Optional<SafeErc20Action> find(UUID actionId);

  Optional<SafeErc20Action> findByIdempotencyKey(
      MerchantId merchantId, IdempotencyKey idempotencyKey);

  SafeErc20Action saveReady(SafeErc20Action ready);

  SafeErc20Action approve(
      UUID actionId, String expectedApprovalHash, String approverId, Instant now);

  Optional<SafeErc20Action> acquireExecution(
      UUID actionId, String executorId, Instant now, Instant leaseUntil);

  SafeErc20Action saveOutcome(SafeErc20Action outcome);
}
