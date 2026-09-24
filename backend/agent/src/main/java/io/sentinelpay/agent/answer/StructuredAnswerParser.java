package io.sentinelpay.agent.answer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Parses model output against the structured answer contract. Any deviation becomes an {@link
 * InvalidAgentAnswerException} so callers can degrade safely while keeping the trace.
 */
public final class StructuredAnswerParser {
  private static final Set<String> KNOWN_FIELDS =
      Set.of("summary", "facts", "inference", "recommendedAction", "citations", "requiresHumanApproval");

  private final ObjectMapper objectMapper;

  public StructuredAnswerParser(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public CopilotAnswer parse(String modelOutput) {
    JsonNode root;
    try {
      root = objectMapper.readTree(modelOutput);
    } catch (JsonProcessingException exception) {
      throw new InvalidAgentAnswerException("Model output is not valid JSON", exception);
    }
    if (root == null || !root.isObject()) {
      throw new InvalidAgentAnswerException("Model output must be a JSON object");
    }
    root.fieldNames().forEachRemaining(name -> {
      if (!KNOWN_FIELDS.contains(name)) {
        throw new InvalidAgentAnswerException("Unknown answer field: " + name);
      }
    });
    String summary = requireText(root, "summary");
    List<String> facts = stringArray(root, "facts");
    List<String> inference = stringArray(root, "inference");
    String recommendedAction = requireText(root, "recommendedAction");
    List<Citation> citations = citations(root.path("citations"));
    JsonNode approval = root.path("requiresHumanApproval");
    if (!approval.isBoolean()) {
      throw new InvalidAgentAnswerException("requiresHumanApproval must be a boolean");
    }
    return new CopilotAnswer(summary, facts, inference, recommendedAction, citations, approval.asBoolean());
  }

  private static String requireText(JsonNode root, String field) {
    JsonNode node = root.path(field);
    if (!node.isTextual() || node.asText().isBlank()) {
      throw new InvalidAgentAnswerException(field + " must be a non-blank string");
    }
    return node.asText();
  }

  private static List<String> stringArray(JsonNode root, String field) {
    JsonNode node = root.path(field);
    if (!node.isArray()) {
      throw new InvalidAgentAnswerException(field + " must be an array of strings");
    }
    List<String> values = new ArrayList<>();
    for (JsonNode element : node) {
      if (!element.isTextual()) {
        throw new InvalidAgentAnswerException(field + " must contain only strings");
      }
      values.add(element.asText());
    }
    return List.copyOf(values);
  }

  private static List<Citation> citations(JsonNode node) {
    if (node.isMissingNode()) {
      return List.of();
    }
    if (!node.isArray()) {
      throw new InvalidAgentAnswerException("citations must be an array");
    }
    List<Citation> citations = new ArrayList<>();
    for (JsonNode element : node) {
      if (!element.isObject()) {
        throw new InvalidAgentAnswerException("Each citation must be an object");
      }
      JsonNode type = element.path("type");
      JsonNode id = element.path("id");
      if (!type.isTextual() || !id.isTextual()) {
        throw new InvalidAgentAnswerException("Citations require textual type and id");
      }
      citations.add(new Citation(type.asText(), id.asText()));
    }
    return List.copyOf(citations);
  }
}
