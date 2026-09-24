package io.sentinelpay.funds;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import java.util.Objects;

public record CreateWithdrawalCommand(
    MerchantId merchantId,
    IdempotencyKey idempotencyKey,
    ChainId chainId,
    EvmAddress tokenAddress,
    EvmAddress destination,
    AtomicAmount amount) {
  public CreateWithdrawalCommand {
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(idempotencyKey, "Idempotency key must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(tokenAddress, "Token address must not be null");
    Objects.requireNonNull(destination, "Destination must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
  }
}
