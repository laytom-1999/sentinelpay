package io.sentinelpay.funds;

/** Deterministic local/testnet withdrawal policy rejection. */
public final class WithdrawalPolicyViolationException extends RuntimeException {
  private final String code;

  public WithdrawalPolicyViolationException(String code, String message) {
    super(message);
    this.code = java.util.Objects.requireNonNull(code, "Policy code must not be null");
  }

  public String code() {
    return code;
  }
}
