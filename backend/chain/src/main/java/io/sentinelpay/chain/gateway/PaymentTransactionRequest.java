package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.PaymentId;
import java.util.Objects;

/** The two controlled calls required for one test-token router payment. */
public record PaymentTransactionRequest(
    PaymentId paymentId,
    ChainId chainId,
    EvmAddress signerAddress,
    AtomicAmount amount,
    ContractCall approvalCall,
    PaymentRouterCall paymentCall) {
  public PaymentTransactionRequest {
    Objects.requireNonNull(paymentId, "Payment ID must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(amount, "Payment amount must not be null");
    Objects.requireNonNull(approvalCall, "Approval call must not be null");
    Objects.requireNonNull(paymentCall, "Payment router call must not be null");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("Payment transaction amount must be positive");
    }
  }
}
