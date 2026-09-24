package io.sentinelpay.domain.payment;

/** Raised only by the aggregate when a lifecycle edge is not part of the approved state graph. */
public final class InvalidPaymentStateTransitionException extends IllegalStateException {
  public InvalidPaymentStateTransitionException(PaymentStatus from, PaymentStatus to) {
    super("Payment cannot transition from " + from + " to " + to);
  }
}
