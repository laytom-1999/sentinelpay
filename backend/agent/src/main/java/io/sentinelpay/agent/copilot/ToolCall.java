package io.sentinelpay.agent.copilot;

import java.util.Map;
import java.util.Objects;

/** One requested tool invocation emitted by the model. */
public record ToolCall(String name, Map<String, Object> arguments) {
  public ToolCall {
    Objects.requireNonNull(name, "Tool call name must not be null");
    arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
  }
}
