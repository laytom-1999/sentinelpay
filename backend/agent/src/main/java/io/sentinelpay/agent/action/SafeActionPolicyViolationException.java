package io.sentinelpay.agent.action;

import java.util.Objects;

public final class SafeActionPolicyViolationException extends IllegalArgumentException {
  private final String code;

  public SafeActionPolicyViolationException(String code, String message) {
    super(message);
    this.code = Objects.requireNonNull(code, "Policy failure code must not be null");
  }

  public String code() {
    return code;
  }
}
