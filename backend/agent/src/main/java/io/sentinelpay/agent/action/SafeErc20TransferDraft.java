package io.sentinelpay.agent.action;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.util.Objects;

/** Untrusted structured intent. It deliberately has no calldata, nonce, fee, key, or bypass field. */
public record SafeErc20TransferDraft(
    MerchantId merchantId,
    ChainId chainId,
    EvmAddress signerAddress,
    EvmAddress tokenAddress,
    EvmAddress recipient,
    AtomicAmount amount) {
  public SafeErc20TransferDraft {
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(tokenAddress, "Token address must not be null");
    Objects.requireNonNull(recipient, "Recipient must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("Safe action amount must be positive");
    }
  }
}
