package io.sentinelpay.agent.action;

/** Stable conflict for approval and execution requests that do not match the action lifecycle. */
public final class InvalidSafeActionStateException extends IllegalStateException {
  public InvalidSafeActionStateException(String message) {
    super(message);
  }
}
