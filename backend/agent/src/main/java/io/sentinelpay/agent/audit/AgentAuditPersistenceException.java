package io.sentinelpay.agent.audit;

/** Raised when a copilot result cannot be durably audited and therefore must not be returned. */
public final class AgentAuditPersistenceException extends RuntimeException {
  public AgentAuditPersistenceException(String message, Throwable cause) {
    super(message, cause);
  }
}
