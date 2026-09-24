package io.sentinelpay.agent.action;

import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.gateway.Erc20TransferRequestFactory;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/** Deterministic policy evaluated independently from all model output. */
public record SafeActionPolicy(
    String version,
    boolean enabled,
    boolean killSwitch,
    ChainProfile chainProfile,
    Set<ChainId> allowedChains,
    Set<EvmAddress> allowedSigners,
    Set<EvmAddress> allowedTokens,
    Set<EvmAddress> allowedRecipients,
    BigInteger maxSingleAmountAtomic,
    BigInteger maxCumulativeAmountAtomic,
    BigInteger maxGasLimit,
    BigInteger maxPriorityFeePerGas,
    BigInteger maxFeePerGas,
    Duration approvalTtl,
    Duration executionLease) {
  public SafeActionPolicy {
    Objects.requireNonNull(version, "Policy version must not be null");
    Objects.requireNonNull(chainProfile, "Chain profile must not be null");
    Objects.requireNonNull(allowedChains, "Allowed chains must not be null");
    Objects.requireNonNull(allowedSigners, "Allowed signers must not be null");
    Objects.requireNonNull(allowedTokens, "Allowed tokens must not be null");
    Objects.requireNonNull(allowedRecipients, "Allowed recipients must not be null");
    Objects.requireNonNull(maxSingleAmountAtomic, "Single-action cap must not be null");
    Objects.requireNonNull(maxCumulativeAmountAtomic, "Cumulative cap must not be null");
    Objects.requireNonNull(maxGasLimit, "Gas cap must not be null");
    Objects.requireNonNull(maxPriorityFeePerGas, "Priority fee cap must not be null");
    Objects.requireNonNull(maxFeePerGas, "Max fee cap must not be null");
    Objects.requireNonNull(approvalTtl, "Approval TTL must not be null");
    Objects.requireNonNull(executionLease, "Execution lease must not be null");
    if (version.isBlank()
        || allowedChains.isEmpty()
        || allowedSigners.isEmpty()
        || allowedTokens.isEmpty()
        || allowedRecipients.isEmpty()
        || maxSingleAmountAtomic.signum() <= 0
        || maxCumulativeAmountAtomic.compareTo(maxSingleAmountAtomic) < 0
        || maxGasLimit.signum() <= 0
        || maxPriorityFeePerGas.signum() <= 0
        || maxFeePerGas.compareTo(maxPriorityFeePerGas) < 0
        || approvalTtl.isZero()
        || approvalTtl.isNegative()
        || executionLease.isZero()
        || executionLease.isNegative()) {
      throw new IllegalArgumentException("Safe action policy contains invalid bounds");
    }
    allowedChains = Set.copyOf(allowedChains);
    allowedSigners = Set.copyOf(allowedSigners);
    allowedTokens = Set.copyOf(allowedTokens);
    allowedRecipients = Set.copyOf(allowedRecipients);
  }

  public void validateDraft(SafeErc20TransferDraft draft) {
    Objects.requireNonNull(draft, "Safe action draft must not be null");
    if (!enabled) {
      reject("SAFE_ACTION_DISABLED", "Safe action execution is disabled");
    }
    if (killSwitch) {
      reject("SAFE_ACTION_KILL_SWITCH", "Safe action kill switch is active");
    }
    if (chainProfile != ChainProfile.LOCAL && chainProfile != ChainProfile.TESTNET) {
      reject("CHAIN_PROFILE_NOT_ALLOWED", "Only local and testnet profiles are allowed");
    }
    if (draft.chainId().value() == 1) {
      reject("MAINNET_NOT_ALLOWED", "Ethereum mainnet is never allowed for safe actions");
    }
    if (!allowedChains.contains(draft.chainId())) {
      reject("CHAIN_NOT_ALLOWED", "Draft chain is not allow-listed");
    }
    if (!allowedSigners.contains(draft.signerAddress())) {
      reject("SIGNER_NOT_ALLOWED", "Draft signer is not allow-listed");
    }
    if (!allowedTokens.contains(draft.tokenAddress())) {
      reject("TOKEN_NOT_ALLOWED", "Draft token is not allow-listed");
    }
    if (!allowedRecipients.contains(draft.recipient())) {
      reject("RECIPIENT_NOT_ALLOWED", "Draft recipient is not allow-listed");
    }
    if (draft.amount().asBigInteger().compareTo(maxSingleAmountAtomic) > 0) {
      reject("SINGLE_AMOUNT_CAP_EXCEEDED", "Draft amount exceeds the single-action cap");
    }
  }

  public void validatePrepared(
      SafeErc20TransferDraft draft, PreparedTransaction transaction) {
    validateDraft(draft);
    var expected =
        new Erc20TransferRequestFactory()
            .create(draft.tokenAddress(), draft.recipient(), draft.amount());
    if (!transaction.chainId().equals(draft.chainId())
        || !transaction.signerAddress().equals(draft.signerAddress())
        || !transaction.targetAddress().equals(expected.target())
        || transaction.valueWei().signum() != 0
        || !transaction.calldata().equals(expected.data())) {
      reject("PREPARED_INTENT_MISMATCH", "Prepared transaction differs from the validated draft");
    }
    if (transaction.gasLimit().compareTo(maxGasLimit) > 0) {
      reject("GAS_LIMIT_CAP_EXCEEDED", "Prepared gas limit exceeds policy");
    }
    if (transaction.maxPriorityFeePerGas().compareTo(maxPriorityFeePerGas) > 0
        || transaction.maxFeePerGas().compareTo(maxFeePerGas) > 0) {
      reject("FEE_CAP_EXCEEDED", "Prepared fees exceed policy");
    }
  }

  private static void reject(String code, String message) {
    throw new SafeActionPolicyViolationException(code, message);
  }
}
