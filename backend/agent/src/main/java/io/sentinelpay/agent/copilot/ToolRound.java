package io.sentinelpay.agent.copilot;

import java.util.Map;
import java.util.Objects;

/** One executed tool round: request plus registry result, kept for the model context and audit. */
public record ToolRound(String toolName, Map<String, Object> arguments, Map<String, Object> result) {
  public ToolRound {
    Objects.requireNonNull(toolName, "Tool name must not be null");
    Objects.requireNonNull(arguments, "Tool arguments must not be null");
    Objects.requireNonNull(result, "Tool result must not be null");
    arguments = Map.copyOf(arguments);
    result = Map.copyOf(result);
  }
}
