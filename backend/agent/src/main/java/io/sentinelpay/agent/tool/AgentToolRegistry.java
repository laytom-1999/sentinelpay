package io.sentinelpay.agent.tool;

import io.sentinelpay.domain.access.AccessDeniedException;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.agent.runtime.AgentExecutors;
import io.sentinelpay.agent.tool.impl.CreateApprovalRequestTool;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The tool allow-list. Only registered tools can run; role checks happen before any resource
 * lookup so failures do not reveal whether a resource exists.
 */
public final class AgentToolRegistry implements AutoCloseable {
  private final Map<String, AgentTool> tools = new ConcurrentHashMap<>();
  private final ExecutorService executor;
  private final Duration timeout;
  private final AtomicBoolean closed = new AtomicBoolean();

  public AgentToolRegistry(Duration timeout) {
    this(timeout, null);
  }

  AgentToolRegistry(Duration timeout, ExecutorService executor) {
    this.timeout = Objects.requireNonNull(timeout, "Tool timeout must not be null");
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("Tool timeout must be positive");
    }
    this.executor =
        executor == null
            ? AgentExecutors.bounded("sentinelpay-agent-tool", 4, 16)
            : executor;
  }

  public void register(AgentTool tool) {
    ensureOpen();
    Objects.requireNonNull(tool, "Tool must not be null");
    if (!tool.schema().readOnly()) {
      throw new IllegalArgumentException("Only read-only tools may be registered for the copilot");
    }
    add(tool);
  }

  /**
   * Registers the single controlled side-effect tool (approval creation). It is allowed to be
   * non-read-only because it can only create PENDING_APPROVAL rows; anything else stays refused.
   */
  public void registerControlledSideEffect(AgentTool tool) {
    ensureOpen();
    Objects.requireNonNull(tool, "Tool must not be null");
    if (!(tool instanceof CreateApprovalRequestTool)
        || tool.schema().readOnly()
        || !CreateApprovalRequestTool.NAME.equals(tool.schema().name())) {
      throw new IllegalArgumentException(
          "Only the predeclared create_approval_request capability may have side effects");
    }
    add(tool);
  }

  private void add(AgentTool tool) {
    AgentTool previous = tools.putIfAbsent(tool.schema().name(), tool);
    if (previous != null) {
      throw new IllegalArgumentException("Tool is already registered: " + tool.schema().name());
    }
  }

  public List<String> toolNames() {
    return tools.keySet().stream().sorted().toList();
  }

  /** Immutable tool definitions exposed to model adapters; execution remains inside this registry. */
  public List<ToolSchema> schemas() {
    return tools.values().stream()
        .map(AgentTool::schema)
        .sorted(java.util.Comparator.comparing(ToolSchema::name))
        .toList();
  }

  public Map<String, Object> invoke(String name, ActorPrincipal actor, Map<String, Object> arguments) {
    Objects.requireNonNull(name, "Tool name must not be null");
    Objects.requireNonNull(actor, "Actor must not be null");
    AgentTool tool = tools.get(name);
    if (tool == null) {
      return error("UNKNOWN_TOOL", "Tool is not on the allow-list: " + name);
    }
    if (actor.roles().stream().noneMatch(tool.schema().roles()::contains)) {
      return error("ACCESS_DENIED", "This identity cannot call " + name);
    }
    Map<String, Object> validation = tool.schema().validate(arguments == null ? Map.of() : arguments);
    if (!Boolean.TRUE.equals(validation.get("valid"))) {
      Map<String, Object> rejected = error("INVALID_ARGUMENTS", "Tool arguments failed schema validation");
      rejected.put("validationErrors", validation.get("errors"));
      return rejected;
    }
    if (closed.get()) {
      return error("TOOL_RUNTIME_CLOSED", "Tool execution is unavailable");
    }
    Future<Map<String, Object>> future;
    try {
      future = executor.submit(() -> tool.execute(actor, arguments == null ? Map.of() : arguments));
    } catch (RejectedExecutionException exception) {
      return error("TOOL_BUSY", "Tool execution capacity is exhausted");
    }
    try {
      return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException exception) {
      future.cancel(true);
      return tool.schema().readOnly()
          ? error("TOOL_TIMEOUT", "Tool " + name + " exceeded its time budget")
          : error(
              "TOOL_RESULT_UNKNOWN",
              "The approval request may have completed; query the target before retrying");
    } catch (ExecutionException exception) {
      Throwable cause = exception.getCause();
      if (cause instanceof AgentToolException toolException) {
        return error(toolException.code(), toolException.getMessage());
      }
      if (cause instanceof AccessDeniedException) {
        return error("ACCESS_DENIED", "This identity cannot read the requested resource");
      }
      if (cause instanceof IllegalArgumentException) {
        return error("INVALID_ARGUMENTS", cause.getMessage());
      }
      return error("TOOL_INTERNAL_ERROR", "Tool execution failed");
    } catch (InterruptedException exception) {
      future.cancel(true);
      Thread.currentThread().interrupt();
      return error("TOOL_INTERRUPTED", "Tool execution was interrupted");
    }
  }

  private void ensureOpen() {
    if (closed.get()) {
      throw new IllegalStateException("Tool registry is closed");
    }
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      executor.shutdownNow();
    }
  }

  private static Map<String, Object> error(String code, String message) {
    Map<String, Object> result = new LinkedHashMap<>();
    Map<String, Object> errorBody = new LinkedHashMap<>();
    errorBody.put("code", code);
    errorBody.put("message", message);
    result.put("error", errorBody);
    return result;
  }
}
