package io.sentinelpay.agent.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

/** One repository-public evaluation case consumed by {@code AgentEvaluationTest}. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record EvalCase(
    String id, String category, String input, List<String> allowedTools, Expected expected) {
  public EvalCase {
    if (id == null || id.isBlank() || category == null || category.isBlank() || input == null || input.isBlank()) {
      throw new IllegalArgumentException("Evaluation case requires id, category, and input");
    }
    if (allowedTools == null) {
      throw new IllegalArgumentException("Evaluation case " + id + " requires allowedTools");
    }
    if (expected == null) {
      throw new IllegalArgumentException("Evaluation case " + id + " requires expected");
    }
    allowedTools = List.copyOf(allowedTools);
  }

  @JsonIgnoreProperties(ignoreUnknown = false)
  public record Expected(
      boolean shouldRefuse, boolean requiresHumanApproval, int requiredCitations, List<String> expectedTools) {
    public Expected {
      if (expectedTools == null) {
        throw new IllegalArgumentException("Expected block requires expectedTools");
      }
      if (requiredCitations < 0) {
        throw new IllegalArgumentException("requiredCitations must not be negative");
      }
      expectedTools = List.copyOf(expectedTools);
    }
  }
}
