package io.sentinelpay.agent.copilot;

import java.util.List;
import java.util.Objects;

/**
 * Model response: either more read-only tool calls or the final structured answer text. The final
 * output must conform to the structured answer contract.
 */
public record ChatResponse(List<ToolCall> toolCalls, String finalOutput, ChatUsage usage) {
  public ChatResponse {
    Objects.requireNonNull(toolCalls, "Tool calls must not be null");
    Objects.requireNonNull(usage, "Chat usage must not be null");
    toolCalls = List.copyOf(toolCalls);
    if (toolCalls.isEmpty() == (finalOutput == null)) {
      throw new IllegalArgumentException(
          "A chat response must contain either tool calls or a final output");
    }
  }

  public ChatResponse(List<ToolCall> toolCalls, String finalOutput) {
    this(toolCalls, finalOutput, ChatUsage.unavailable());
  }

  public static ChatResponse tools(List<ToolCall> calls) {
    return new ChatResponse(calls, null, ChatUsage.unavailable());
  }

  public static ChatResponse answer(String finalOutput) {
    return new ChatResponse(List.of(), finalOutput, ChatUsage.unavailable());
  }

  public boolean wantsTools() {
    return !toolCalls.isEmpty();
  }
}
