package io.sentinelpay.agent.tool;

/** Stable per-tool failure code surfaced to the model and the audit log. */
public final class AgentToolException extends RuntimeException {
  private final String code;

  public AgentToolException(String code, String message) {
    super(message);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
