package io.sentinelpay.agent.answer;

import java.util.Objects;
import java.util.Set;

/** One verifiable evidence reference attached to a copilot answer. */
public record Citation(String type, String id) {
  private static final Set<String> ALLOWED_TYPES = Set.of("payment", "transaction", "event", "runbook");

  public Citation {
    Objects.requireNonNull(type, "Citation type must not be null");
    Objects.requireNonNull(id, "Citation id must not be null");
    if (!ALLOWED_TYPES.contains(type)) {
      throw new InvalidAgentAnswerException("Unknown citation type: " + type);
    }
    if (id.isBlank()) {
      throw new InvalidAgentAnswerException("Citation id must not be blank");
    }
  }
}
