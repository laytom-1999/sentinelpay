package io.sentinelpay.funds;

/** Canonical lifecycle of one allow-listed ERC20 deposit observation. */
public enum DepositStatus {
  DETECTED,
  CONFIRMING,
  CREDITED,
  REVERSED,
  RECONCILIATION_REQUIRED
}
