package io.sentinelpay.agent.audit;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One immutable copilot audit row: conversation, model/prompt version, tool names, outcome,
 * latency, estimated token cost, and the trace that links it to the originating request.
 */
public record AgentAuditEntry(
    UUID id,
    String conversationId,
    String merchantId,
    String actorId,
    String providerName,
    String modelName,
    String promptVersion,
    String questionDigest,
    List<String> toolCalls,
    List<String> retrievalReferences,
    String outcome,
    Duration duration,
    long estimatedTokens,
    Integer promptTokens,
    Integer completionTokens,
    Integer totalTokens,
    String traceId,
    Instant occurredAt) {
  public AgentAuditEntry {
    Objects.requireNonNull(id, "Audit ID must not be null");
    Objects.requireNonNull(conversationId, "Conversation ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(actorId, "Actor ID must not be null");
    Objects.requireNonNull(providerName, "Provider name must not be null");
    Objects.requireNonNull(modelName, "Model name must not be null");
    Objects.requireNonNull(promptVersion, "Prompt version must not be null");
    Objects.requireNonNull(questionDigest, "Question digest must not be null");
    Objects.requireNonNull(toolCalls, "Tool calls must not be null");
    Objects.requireNonNull(retrievalReferences, "Retrieval references must not be null");
    Objects.requireNonNull(outcome, "Outcome must not be null");
    Objects.requireNonNull(duration, "Duration must not be null");
    Objects.requireNonNull(traceId, "Trace ID must not be null");
    Objects.requireNonNull(occurredAt, "Occurrence time must not be null");
    toolCalls = List.copyOf(toolCalls);
    retrievalReferences = List.copyOf(retrievalReferences);
  }

  /** Compatibility constructor retained for offline tests and older adapters. */
  public AgentAuditEntry(
      UUID id,
      String conversationId,
      String actorId,
      String modelName,
      String promptVersion,
      String questionDigest,
      List<String> toolCalls,
      String outcome,
      Duration duration,
      long estimatedTokens,
      String traceId,
      Instant occurredAt) {
    this(
        id,
        conversationId,
        "unknown",
        actorId,
        "offline",
        modelName,
        promptVersion,
        questionDigest,
        toolCalls,
        List.of(),
        outcome,
        duration,
        estimatedTokens,
        null,
        null,
        null,
        traceId,
        occurredAt);
  }
}
