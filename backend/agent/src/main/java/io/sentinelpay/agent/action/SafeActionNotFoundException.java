package io.sentinelpay.agent.action;

/** Scope-safe absence used by HTTP adapters without revealing another merchant's action. */
public final class SafeActionNotFoundException extends RuntimeException {
  public SafeActionNotFoundException() {
    super("Safe action evidence was not found");
  }
}
