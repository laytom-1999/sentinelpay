package io.sentinelpay.funds;

/** Stable business conflict used when an atomic freeze would overdraw available funds. */
public final class InsufficientAvailableBalanceException extends RuntimeException {
  public InsufficientAvailableBalanceException() {
    super("Available balance is insufficient for this withdrawal");
  }
}
