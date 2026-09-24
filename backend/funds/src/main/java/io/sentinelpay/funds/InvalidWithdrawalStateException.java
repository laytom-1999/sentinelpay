package io.sentinelpay.funds;

/** Raised when a command would violate the explicit withdrawal state machine. */
public final class InvalidWithdrawalStateException extends RuntimeException {
  public InvalidWithdrawalStateException(WithdrawalStatus current, WithdrawalStatus target) {
    super("Withdrawal cannot transition from " + current + " to " + target);
  }
}
