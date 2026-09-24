package io.sentinelpay.payment;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.Token;
import java.util.Objects;

/** Validated command boundary; it has no Spring Web or EVM adapter dependency. */
public record CreatePaymentCommand(
    MerchantId merchantId,
    IdempotencyKey idempotencyKey,
    ChainId chainId,
    Token token,
    AtomicAmount amount,
    EvmAddress recipient) {
  public CreatePaymentCommand {
    Objects.requireNonNull(merchantId, "merchant ID must not be null");
    Objects.requireNonNull(idempotencyKey, "idempotency key must not be null");
    Objects.requireNonNull(chainId, "chain ID must not be null");
    Objects.requireNonNull(token, "token must not be null");
    Objects.requireNonNull(amount, "amount must not be null");
    Objects.requireNonNull(recipient, "recipient must not be null");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("Payment amount must be positive");
    }
  }
}
