package io.sentinelpay.agent.copilot;

/** Stable provider failure used by the service to degrade safely and write an audit outcome. */
public final class AgentModelException extends RuntimeException {
  private final String code;

  public AgentModelException(String code, String message) {
    super(message);
    this.code = code;
  }

  public AgentModelException(String code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
