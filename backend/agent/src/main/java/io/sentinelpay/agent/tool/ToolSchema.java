package io.sentinelpay.agent.tool;

import io.sentinelpay.domain.access.ActorRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Declarative tool contract: inputs, outputs, allowed roles, read-only flag, and error codes.
 * Validation is strict: unknown fields, missing required fields, and wrong types are all rejected.
 */
public record ToolSchema(
    String name,
    String description,
    boolean readOnly,
    Set<ActorRole> roles,
    Map<String, ParamSpec> parameters,
    List<String> required,
    List<String> errorCodes) {
  public ToolSchema {
    Objects.requireNonNull(name, "Tool name must not be null");
    Objects.requireNonNull(description, "Tool description must not be null");
    Objects.requireNonNull(roles, "Tool roles must not be null");
    Objects.requireNonNull(parameters, "Tool parameters must not be null");
    Objects.requireNonNull(required, "Tool required list must not be null");
    Objects.requireNonNull(errorCodes, "Tool error codes must not be null");
    if (name.isBlank() || description.isBlank()) {
      throw new IllegalArgumentException("Tool name and description must not be blank");
    }
    if (roles.isEmpty()) {
      throw new IllegalArgumentException("Tool must name at least one allowed role");
    }
    if (!parameters.keySet().containsAll(required)) {
      throw new IllegalArgumentException("Required parameters must be declared");
    }
    roles = Set.copyOf(roles);
    parameters = Map.copyOf(parameters);
    required = List.copyOf(required);
    errorCodes = List.copyOf(errorCodes);
  }

  /** Rejects unknown fields, missing required fields, and wrong-typed values. */
  public Map<String, Object> validate(Map<String, Object> arguments) {
    Objects.requireNonNull(arguments, "Tool arguments must not be null");
    List<String> errors = new ArrayList<>();
    for (String key : arguments.keySet()) {
      if (!parameters.containsKey(key)) {
        errors.add("Unknown field: " + key);
      }
    }
    for (String key : required) {
      if (!arguments.containsKey(key) || arguments.get(key) == null) {
        errors.add("Missing required field: " + key);
      }
    }
    for (Map.Entry<String, ParamSpec> parameter : parameters.entrySet()) {
      Object value = arguments.get(parameter.getKey());
      if (value == null) {
        continue;
      }
      if (!parameter.getValue().matches(value)) {
        errors.add(
            "Field " + parameter.getKey() + " must be of type " + parameter.getValue().type());
      }
    }
    Map<String, Object> result = new LinkedHashMap<>();
    if (errors.isEmpty()) {
      result.put("valid", true);
      return result;
    }
    result.put("valid", false);
    result.put("errors", List.copyOf(errors));
    return result;
  }

  public record ParamSpec(String type, String description) {
    public ParamSpec {
      Objects.requireNonNull(type, "Parameter type must not be null");
      Objects.requireNonNull(description, "Parameter description must not be null");
      if (!Set.of("string", "uuid", "integer").contains(type)) {
        throw new IllegalArgumentException("Unsupported parameter type: " + type);
      }
    }

    boolean matches(Object value) {
      return switch (type) {
        case "string" -> value instanceof String;
        case "uuid" -> value instanceof String text && parseableUuid(text);
        case "integer" -> value instanceof Integer || value instanceof Long;
        default -> false;
      };
    }

    private static boolean parseableUuid(String text) {
      try {
        UUID.fromString(text);
        return true;
      } catch (IllegalArgumentException exception) {
        return false;
      }
    }
  }
}
