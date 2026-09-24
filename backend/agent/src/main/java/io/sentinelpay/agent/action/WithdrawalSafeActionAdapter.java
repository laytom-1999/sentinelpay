package io.sentinelpay.agent.action;

import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.funds.CreateWithdrawalCommand;
import io.sentinelpay.funds.Withdrawal;
import io.sentinelpay.funds.WithdrawalService;
import java.util.Objects;
import java.util.UUID;

/** Production adapter; all nonce, signing, broadcasting, and finality state stays in funds/chain. */
public final class WithdrawalSafeActionAdapter implements SafeActionWithdrawalPort {
  private final WithdrawalService withdrawals;

  public WithdrawalSafeActionAdapter(WithdrawalService withdrawals) {
    this.withdrawals = Objects.requireNonNull(withdrawals, "Withdrawal service must not be null");
  }

  @Override
  public PreparedSafeWithdrawal prepare(
      ActorPrincipal actor, IdempotencyKey idempotencyKey, SafeErc20TransferDraft draft) {
    Withdrawal withdrawal =
        withdrawals
            .createForSafeAction(
                actor,
                new CreateWithdrawalCommand(
                    draft.merchantId(),
                    idempotencyKey,
                    draft.chainId(),
                    draft.tokenAddress(),
                    draft.recipient(),
                    draft.amount()))
            .withdrawal();
    try {
      var prepared =
          withdrawals.prepareSafeAction(actor, draft.merchantId(), withdrawal.id());
      return new PreparedSafeWithdrawal(
          withdrawal.id(), prepared.prepared(), prepared.simulation());
    } catch (RuntimeException failure) {
      withdrawals.releaseSafeAction(
          actor, draft.merchantId(), withdrawal.id(), failureCode(failure));
      throw failure;
    }
  }

  @Override
  public SafeActionWithdrawalOutcome execute(
      ActorPrincipal actor,
      SafeErc20TransferDraft draft,
      UUID withdrawalId,
      UUID operationId,
      String approvedUnsignedPayloadHash) {
    Withdrawal withdrawal =
        withdrawals
            .executeSafeAction(
                actor,
                draft.merchantId(),
                withdrawalId,
                operationId,
                approvedUnsignedPayloadHash)
            .orElseThrow(() -> new IllegalArgumentException("Unknown safe action withdrawal"));
    return new SafeActionWithdrawalOutcome(
        withdrawal.status().name(),
        withdrawal.transactionHash() == null ? null : withdrawal.transactionHash().value());
  }

  @Override
  public void release(
      ActorPrincipal actor,
      SafeErc20TransferDraft draft,
      UUID withdrawalId,
      String failureCode) {
    withdrawals.releaseSafeAction(actor, draft.merchantId(), withdrawalId, failureCode);
  }

  private static String failureCode(RuntimeException failure) {
    if (failure instanceof io.sentinelpay.chain.gateway.ChainGatewayException chainFailure) {
      return chainFailure.code();
    }
    if (failure instanceof SafeActionPolicyViolationException policyFailure) {
      return policyFailure.code();
    }
    return "SAFE_ACTION_PREPARATION_FAILED";
  }
}
