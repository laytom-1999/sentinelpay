package io.sentinelpay.agent.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Durable append-only PostgreSQL audit store. Questions are stored only as bounded digests. */
public final class JdbcAgentAuditStore implements AgentAuditStore {
  private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

  private final JdbcTemplate jdbc;
  private final ObjectMapper objectMapper;

  public JdbcAgentAuditStore(DataSource dataSource, ObjectMapper objectMapper) {
    this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "Data source must not be null"));
    this.objectMapper = Objects.requireNonNull(objectMapper, "Object mapper must not be null");
  }

  @Override
  public void append(AgentAuditEntry entry) {
    jdbc.update(
        """
        insert into agent_audit_log
            (id, conversation_id, merchant_id, actor_id, provider_name, model_name,
             prompt_version, question_digest, tool_calls, retrieval_references, outcome,
             duration_ms, estimated_tokens, prompt_tokens, completion_tokens, total_tokens,
             trace_id, occurred_at)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        entry.id(),
        entry.conversationId(),
        entry.merchantId(),
        entry.actorId(),
        entry.providerName(),
        entry.modelName(),
        entry.promptVersion(),
        entry.questionDigest(),
        json(entry.toolCalls()),
        json(entry.retrievalReferences()),
        entry.outcome(),
        entry.duration().toMillis(),
        entry.estimatedTokens(),
        entry.promptTokens(),
        entry.completionTokens(),
        entry.totalTokens(),
        entry.traceId(),
        java.time.OffsetDateTime.ofInstant(entry.occurredAt(), java.time.ZoneOffset.UTC));
  }

  @Override
  public List<AgentAuditEntry> entries() {
    return jdbc.query(
        "select * from agent_audit_log order by occurred_at, id", this::mapEntry);
  }

  private AgentAuditEntry mapEntry(ResultSet resultSet, int rowNumber) throws SQLException {
    return new AgentAuditEntry(
        resultSet.getObject("id", java.util.UUID.class),
        resultSet.getString("conversation_id"),
        resultSet.getString("merchant_id"),
        resultSet.getString("actor_id"),
        resultSet.getString("provider_name"),
        resultSet.getString("model_name"),
        resultSet.getString("prompt_version"),
        resultSet.getString("question_digest"),
        strings(resultSet.getString("tool_calls")),
        strings(resultSet.getString("retrieval_references")),
        resultSet.getString("outcome"),
        Duration.ofMillis(resultSet.getLong("duration_ms")),
        resultSet.getLong("estimated_tokens"),
        nullableInteger(resultSet, "prompt_tokens"),
        nullableInteger(resultSet, "completion_tokens"),
        nullableInteger(resultSet, "total_tokens"),
        resultSet.getString("trace_id"),
        resultSet.getObject("occurred_at", java.time.OffsetDateTime.class).toInstant());
  }

  private String json(List<String> values) {
    try {
      return objectMapper.writeValueAsString(values);
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("Audit metadata is not serializable", exception);
    }
  }

  private List<String> strings(String json) {
    try {
      return objectMapper.readValue(json, STRING_LIST);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Stored audit metadata is invalid", exception);
    }
  }

  private static Integer nullableInteger(ResultSet resultSet, String column) throws SQLException {
    int value = resultSet.getInt(column);
    return resultSet.wasNull() ? null : value;
  }
}
