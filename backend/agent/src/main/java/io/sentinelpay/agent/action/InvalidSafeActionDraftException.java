package io.sentinelpay.agent.action;

public final class InvalidSafeActionDraftException extends IllegalArgumentException {
  public InvalidSafeActionDraftException(String message, Throwable cause) {
    super(message, cause);
  }

  public InvalidSafeActionDraftException(String message) {
    super(message);
  }
}
