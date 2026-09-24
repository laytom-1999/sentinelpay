package io.sentinelpay.agent.answer;

import java.util.List;
import java.util.Objects;

/**
 * Structured copilot output. The model may only state facts it can cite; without evidence the
 * answer must say so instead of inventing facts.
 */
public record CopilotAnswer(
    String summary,
    List<String> facts,
    List<String> inference,
    String recommendedAction,
    List<Citation> citations,
    boolean requiresHumanApproval) {
  public static final String INSUFFICIENT_EVIDENCE = "Insufficient evidence to judge";

  public CopilotAnswer {
    Objects.requireNonNull(summary, "Summary must not be null");
    Objects.requireNonNull(facts, "Facts must not be null");
    Objects.requireNonNull(inference, "Inference must not be null");
    Objects.requireNonNull(recommendedAction, "Recommended action must not be null");
    Objects.requireNonNull(citations, "Citations must not be null");
    if (summary.isBlank()) {
      throw new InvalidAgentAnswerException("Answer summary must not be blank");
    }
    facts = List.copyOf(facts);
    inference = List.copyOf(inference);
    citations = List.copyOf(citations);
  }

  /** Answers that cite nothing and state no fact must be labelled insufficient, not fabricated. */
  public boolean hasEvidence() {
    return !facts.isEmpty() || !citations.isEmpty();
  }

  public static CopilotAnswer insufficient(String recommendedAction) {
    return new CopilotAnswer(
        INSUFFICIENT_EVIDENCE, List.of(), List.of(), recommendedAction, List.of(), false);
  }
}
