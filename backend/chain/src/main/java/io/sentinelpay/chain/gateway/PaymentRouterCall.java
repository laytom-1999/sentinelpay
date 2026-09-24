package io.sentinelpay.chain.gateway;

import io.sentinelpay.domain.model.EvmAddress;
import java.util.Objects;

/** Encoded PaymentRouter pay call, retaining its derived bytes32 reference for auditability. */
public record PaymentRouterCall(EvmAddress target, String data, String paymentReference) {
  public PaymentRouterCall {
    Objects.requireNonNull(target, "Payment router target must not be null");
    Objects.requireNonNull(data, "Payment router call data must not be null");
    Objects.requireNonNull(paymentReference, "Payment reference must not be null");
    if (!paymentReference.matches("(?i)^0x[0-9a-f]{64}$")) {
      throw new IllegalArgumentException("Payment reference must be a bytes32 hexadecimal value");
    }
  }
}
