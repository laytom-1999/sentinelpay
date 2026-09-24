package io.sentinelpay.agent.copilot;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.agent.tool.ToolSchema;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;

/** Publishes a strict JSON schema to Spring AI without granting it direct execution authority. */
public final class SpringAiToolCallbackAdapter implements ToolCallback {
  private final ToolDefinition definition;

  public SpringAiToolCallbackAdapter(ToolSchema schema, ObjectMapper objectMapper) {
    Objects.requireNonNull(schema, "Tool schema must not be null");
    Objects.requireNonNull(objectMapper, "Object mapper must not be null");
    this.definition =
        DefaultToolDefinition.builder()
            .name(schema.name())
            .description(schema.description())
            .inputSchema(jsonSchema(schema, objectMapper))
            .build();
  }

  @Override
  public ToolDefinition getToolDefinition() {
    return definition;
  }

  @Override
  public String call(String toolInput) {
    throw new UnsupportedOperationException(
        "Spring AI must not execute SentinelPay tools directly; use AgentToolRegistry");
  }

  private static String jsonSchema(ToolSchema schema, ObjectMapper objectMapper) {
    Map<String, Object> properties = new LinkedHashMap<>();
    schema.parameters().forEach(
        (name, parameter) -> {
          Map<String, Object> spec = new LinkedHashMap<>();
          spec.put("type", "integer".equals(parameter.type()) ? "integer" : "string");
          if ("uuid".equals(parameter.type())) {
            spec.put("format", "uuid");
          }
          spec.put("description", parameter.description());
          properties.put(name, spec);
        });
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("type", "object");
    root.put("properties", properties);
    root.put("required", schema.required());
    root.put("additionalProperties", false);
    try {
      return objectMapper.writeValueAsString(root);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("Tool schema cannot be serialized", exception);
    }
  }
}
