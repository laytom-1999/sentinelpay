package io.sentinelpay.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import io.sentinelpay.agent.audit.AgentAuditEntry;
import io.sentinelpay.agent.audit.AgentAuditStore;
import io.sentinelpay.agent.tool.AgentTool;
import io.sentinelpay.agent.tool.AgentToolRegistry;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.model.RequestHash;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thin MCP-to-Agent adapter. It owns no repository and can only invoke the four predeclared
 * read-only Agent facades.
 */
public final class ReadOnlyMcpToolAdapter implements AutoCloseable {
  private static final Logger LOGGER = LoggerFactory.getLogger(ReadOnlyMcpToolAdapter.class);
  private static final int MAX_AUDIT_VALUE_CHARS = 120;

  private final AgentToolRegistry registry;
  private final AgentAuditStore auditStore;
  private final ObjectMapper objectMapper;
  private final Clock clock;
  private final int maximumResponseCharacters;
  private final List<McpServerFeatures.SyncToolSpecification> specifications;

  public ReadOnlyMcpToolAdapter(
      List<AgentTool> tools,
      AgentAuditStore auditStore,
      ObjectMapper objectMapper,
      Clock clock,
      Duration toolTimeout,
      int maximumResponseCharacters) {
    Objects.requireNonNull(tools, "MCP tools must not be null");
    this.auditStore = Objects.requireNonNull(auditStore, "Audit store must not be null");
    this.objectMapper = Objects.requireNonNull(objectMapper, "Object mapper must not be null").copy();
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
    if (maximumResponseCharacters < 1_024 || maximumResponseCharacters > 1_000_000) {
      throw new IllegalArgumentException("MCP response character limit must be between 1024 and 1000000");
    }
    this.maximumResponseCharacters = maximumResponseCharacters;
    this.registry = new AgentToolRegistry(Objects.requireNonNull(toolTimeout, "Tool timeout must not be null"));

    Map<String, AgentTool> byName = new LinkedHashMap<>();
    for (AgentTool tool : tools) {
      Objects.requireNonNull(tool, "MCP tool must not be null");
      if (!tool.schema().readOnly() || !McpToolContracts.names().contains(tool.schema().name())) {
        throw new IllegalArgumentException("MCP accepts only its predeclared read-only tools");
      }
      if (byName.putIfAbsent(tool.schema().name(), tool) != null) {
        throw new IllegalArgumentException("Duplicate MCP tool: " + tool.schema().name());
      }
    }
    if (!byName.keySet().equals(McpToolContracts.names())) {
      throw new IllegalArgumentException("MCP requires exactly the fixed read-only tool set");
    }

    List<McpServerFeatures.SyncToolSpecification> built = new ArrayList<>();
    for (McpToolContract contract : McpToolContracts.all()) {
      AgentTool tool = byName.get(contract.name());
      registry.register(tool);
      McpSchema.Tool definition =
          McpSchema.Tool.builder(contract.name(), contract.inputSchema())
              .description(contract.description())
              .outputSchema(contract.outputSchema())
              .annotations(
                  McpSchema.ToolAnnotations.builder()
                      .readOnlyHint(true)
                      .destructiveHint(false)
                      .idempotentHint(true)
                      .openWorldHint(false)
                      .build())
              .build();
      built.add(
          McpServerFeatures.SyncToolSpecification.builder()
              .tool(definition)
              .callHandler(
                  (exchange, request) ->
                      invoke(
                          exchange.transportContext(),
                          exchange.sessionId(),
                          exchange.getClientInfo(),
                          request))
              .build());
    }
    this.specifications = List.copyOf(built);
  }

  public List<McpServerFeatures.SyncToolSpecification> specifications() {
    return specifications;
  }

  McpSchema.CallToolResult invoke(
      McpTransportContext context,
      String sessionId,
      McpSchema.Implementation clientInfo,
      McpSchema.CallToolRequest request) {
    Objects.requireNonNull(context, "MCP transport context must not be null");
    Objects.requireNonNull(request, "MCP tool request must not be null");
    Object candidate = context.get(McpRequestContext.ACTOR_KEY);
    if (!(candidate instanceof ActorPrincipal actor)) {
      return result(error("UNAUTHENTICATED", "Authentication is required."), true);
    }

    long started = System.nanoTime();
    Map<String, Object> arguments = request.arguments() == null ? Map.of() : request.arguments();
    Map<String, Object> invocation = registry.invoke(request.name(), actor, arguments);
    boolean failed = invocation.containsKey("error");
    String outcome = failed ? errorCode(invocation) : "SUCCESS";
    String serialized;
    try {
      serialized = objectMapper.writeValueAsString(invocation);
    } catch (JsonProcessingException exception) {
      invocation = error("SERIALIZATION_FAILED", "Tool result could not be serialized.");
      failed = true;
      outcome = "SERIALIZATION_FAILED";
      serialized = serializeOrError(invocation);
    }
    if (serialized.length() > maximumResponseCharacters) {
      invocation = error("RESULT_LIMIT_EXCEEDED", "Tool result exceeded the configured response limit.");
      failed = true;
      outcome = "RESULT_LIMIT_EXCEEDED";
      serialized = serializeOrError(invocation);
    }

    try {
      auditStore.append(
          auditEntry(
              actor,
              request.name(),
              arguments,
              invocation,
              outcome,
              sessionId,
              clientInfo,
              traceId(context),
              Duration.ofNanos(System.nanoTime() - started)));
    } catch (RuntimeException exception) {
      LOGGER.error("MCP tool result withheld because its audit record could not be persisted");
      invocation = error("AUDIT_UNAVAILABLE", "Tool result was withheld because audit persistence failed.");
      failed = true;
      serialized = serializeOrError(invocation);
    }
    return result(invocation, failed, serialized);
  }

  private AgentAuditEntry auditEntry(
      ActorPrincipal actor,
      String toolName,
      Map<String, Object> arguments,
      Map<String, Object> invocation,
      String outcome,
      String sessionId,
      McpSchema.Implementation clientInfo,
      String traceId,
      Duration duration) {
    String merchantId =
        actor.merchantScopes().stream().filter(scope -> !"*".equals(scope)).findFirst().orElse("unscoped");
    String clientName = clientInfo == null ? "unknown-client" : bounded(clientInfo.name());
    String clientVersion = clientInfo == null ? "unknown" : bounded(clientInfo.version());
    return new AgentAuditEntry(
        UUID.randomUUID(),
        boundedSession(sessionId),
        bounded(merchantId),
        bounded(actor.actorId()),
        "mcp",
        bounded(clientName + "/" + clientVersion),
        "mcp-" + McpProtocol.SPECIFICATION_REVISION,
        argumentDigest(toolName, arguments),
        List.of(toolName),
        retrievalReferences(invocation),
        bounded(outcome),
        duration,
        0,
        null,
        null,
        null,
        boundedTrace(traceId),
        clock.instant());
  }

  private String argumentDigest(String toolName, Map<String, Object> arguments) {
    try {
      Map<String, Object> digestInput = new TreeMap<>();
      digestInput.put("arguments", new TreeMap<>(arguments));
      digestInput.put("tool", toolName);
      return RequestHash.sha256OfCanonicalUtf8(objectMapper.writeValueAsString(digestInput)).value();
    } catch (JsonProcessingException exception) {
      return RequestHash.sha256OfCanonicalUtf8(toolName + ":unserializable").value();
    }
  }

  private static List<String> retrievalReferences(Map<String, Object> invocation) {
    Object hits = invocation.get("hits");
    if (!(hits instanceof List<?> list)) {
      return List.of();
    }
    return list.stream()
        .limit(10)
        .filter(Map.class::isInstance)
        .map(Map.class::cast)
        .map(hit -> hit.get("source"))
        .filter(Objects::nonNull)
        .map(String::valueOf)
        .map(ReadOnlyMcpToolAdapter::bounded)
        .toList();
  }

  private McpSchema.CallToolResult result(Map<String, Object> body, boolean failed) {
    return result(body, failed, serializeOrError(body));
  }

  private static McpSchema.CallToolResult result(
      Map<String, Object> body, boolean failed, String serialized) {
    return McpSchema.CallToolResult.builder()
        .addTextContent(serialized)
        .structuredContent(body)
        .isError(failed)
        .build();
  }

  private String serializeOrError(Map<String, Object> body) {
    try {
      return objectMapper.writeValueAsString(body);
    } catch (JsonProcessingException exception) {
      return "{\"error\":{\"code\":\"SERIALIZATION_FAILED\",\"message\":\"Tool result could not be serialized.\"}}";
    }
  }

  private static Map<String, Object> error(String code, String message) {
    Map<String, Object> error = new LinkedHashMap<>();
    error.put("code", code);
    error.put("message", message);
    return Map.of("error", Map.copyOf(error));
  }

  private static String errorCode(Map<String, Object> result) {
    Object error = result.get("error");
    if (error instanceof Map<?, ?> errorBody) {
      return bounded(String.valueOf(errorBody.get("code")));
    }
    return "TOOL_ERROR";
  }

  private static String traceId(McpTransportContext context) {
    Object traceId = context.get(McpRequestContext.TRACE_ID_KEY);
    return traceId == null ? "unknown" : String.valueOf(traceId);
  }

  private static String boundedSession(String value) {
    if (value == null || value.isBlank()) {
      return "mcp-session-unknown";
    }
    return value.length() <= 240 ? value : value.substring(0, 240);
  }

  private static String boundedTrace(String value) {
    if (value == null || value.isBlank()) {
      return "unknown";
    }
    return value.length() <= 128 ? value : value.substring(0, 128);
  }

  private static String bounded(String value) {
    String normalized = value == null || value.isBlank() ? "unknown" : value;
    return normalized.length() <= MAX_AUDIT_VALUE_CHARS
        ? normalized
        : normalized.substring(0, MAX_AUDIT_VALUE_CHARS);
  }

  @Override
  public void close() {
    registry.close();
  }
}
