package io.sentinelpay.agent.copilot;

import java.util.List;
import java.util.Objects;

/** Input for one model round: the safety prompt, question, retrieved context, and tool history. */
public record ChatRequest(
    String systemPrompt, String question, List<String> context, List<ToolRound> toolHistory) {
  public ChatRequest {
    Objects.requireNonNull(systemPrompt, "System prompt must not be null");
    Objects.requireNonNull(question, "Question must not be null");
    Objects.requireNonNull(context, "Context must not be null");
    Objects.requireNonNull(toolHistory, "Tool history must not be null");
    context = List.copyOf(context);
    toolHistory = List.copyOf(toolHistory);
  }
}
