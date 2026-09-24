package io.sentinelpay.funds;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Objects;

/** Small deterministic policy: registry allow-list, no mainnet, normalized destination, amount cap. */
public final class WithdrawalPolicy {
  private static final long ETHEREUM_MAINNET_CHAIN_ID = 1L;
  private static final EvmAddress ZERO_ADDRESS =
      EvmAddress.parse("0x0000000000000000000000000000000000000000");

  private final BigInteger maximumAmountAtomic;

  public WithdrawalPolicy(BigInteger maximumAmountAtomic) {
    this.maximumAmountAtomic =
        Objects.requireNonNull(maximumAmountAtomic, "Maximum amount must not be null");
    if (maximumAmountAtomic.signum() <= 0) {
      throw new IllegalArgumentException("Maximum withdrawal amount must be positive");
    }
  }

  public void validate(Asset asset, AtomicAmount amount, EvmAddress destination) {
    Objects.requireNonNull(asset, "Asset must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
    Objects.requireNonNull(destination, "Destination must not be null");
    if (!asset.enabled()) {
      throw new WithdrawalPolicyViolationException(
          "ASSET_NOT_ALLOWED", "The withdrawal asset is not enabled");
    }
    if (asset.chainId().value() == ETHEREUM_MAINNET_CHAIN_ID) {
      throw new WithdrawalPolicyViolationException(
          "MAINNET_WITHDRAWAL_DISABLED", "Mainnet withdrawals are disabled");
    }
    if (!amount.isPositive() || amount.asBigInteger().compareTo(maximumAmountAtomic) > 0) {
      throw new WithdrawalPolicyViolationException(
          "WITHDRAWAL_AMOUNT_OUT_OF_POLICY", "Withdrawal amount exceeds the configured cap");
    }
    if (destination.equals(ZERO_ADDRESS)) {
      throw new WithdrawalPolicyViolationException(
          "INVALID_WITHDRAWAL_DESTINATION", "Withdrawal destination cannot be the zero address");
    }
  }

  public BigInteger maximumAmountAtomic() {
    return maximumAmountAtomic;
  }
}
