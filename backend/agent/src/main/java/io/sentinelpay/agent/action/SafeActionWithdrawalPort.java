package io.sentinelpay.agent.action;

import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.model.IdempotencyKey;
import java.util.UUID;

/** Dedicated bridge to the Plan 19 withdrawal and transaction runtime. */
public interface SafeActionWithdrawalPort {
  PreparedSafeWithdrawal prepare(
      ActorPrincipal actor, IdempotencyKey safeActionIdempotencyKey, SafeErc20TransferDraft draft);

  SafeActionWithdrawalOutcome execute(
      ActorPrincipal actor,
      SafeErc20TransferDraft draft,
      UUID withdrawalId,
      UUID operationId,
      String approvedUnsignedPayloadHash);

  void release(
      ActorPrincipal actor,
      SafeErc20TransferDraft draft,
      UUID withdrawalId,
      String failureCode);
}
