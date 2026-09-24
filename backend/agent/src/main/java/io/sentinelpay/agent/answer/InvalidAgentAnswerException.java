package io.sentinelpay.agent.answer;

/** Rejects model output that violates the structured answer contract. */
public final class InvalidAgentAnswerException extends RuntimeException {
  public InvalidAgentAnswerException(String message) {
    super(message);
  }

  public InvalidAgentAnswerException(String message, Throwable cause) {
    super(message, cause);
  }
}
