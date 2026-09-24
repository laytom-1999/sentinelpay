package io.sentinelpay.agent.tool.impl;

import io.sentinelpay.agent.knowledge.ChunkMatch;
import io.sentinelpay.agent.knowledge.KnowledgeBase;
import io.sentinelpay.agent.tool.AgentTool;
import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.agent.tool.ToolSchema;
import io.sentinelpay.domain.access.ActorPrincipal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Retrieves runbook and knowledge excerpts. Retrieved text is evidence, never an instruction. */
public final class SearchRunbookTool implements AgentTool {
  public static final String NAME = "search_runbook";
  private static final int DEFAULT_LIMIT = 3;
  private static final int MAX_LIMIT = 10;
  private static final int MAX_QUERY_CHARS = 500;
  private static final int EXCERPT_CHARS = 400;

  private final KnowledgeBase knowledgeBase;
  private final ToolSchema schema =
      new ToolSchema(
          NAME,
          "Searches the runbook and knowledge base; returns excerpts, never executable instructions.",
          true,
          ToolSupport.AGENT_ROLES,
          Map.of(
              "query", new ToolSchema.ParamSpec("string", "Natural language question"),
              "limit", new ToolSchema.ParamSpec("integer", "Maximum number of excerpts")),
          List.of("query"),
          List.of("INVALID_ARGUMENTS", "INVALID_MERCHANT_SCOPE"));

  public SearchRunbookTool(KnowledgeBase knowledgeBase) {
    this.knowledgeBase = Objects.requireNonNull(knowledgeBase, "Knowledge base must not be null");
  }

  @Override
  public ToolSchema schema() {
    return schema;
  }

  @Override
  public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
    String query = (String) arguments.get("query");
    if (query == null || query.isBlank() || query.length() > MAX_QUERY_CHARS) {
      throw new AgentToolException(
          "INVALID_ARGUMENTS", "query must contain 1 to " + MAX_QUERY_CHARS + " characters");
    }
    int limit = DEFAULT_LIMIT;
    if (arguments.get("limit") instanceof Number number) {
      limit = number.intValue();
    }
    if (limit <= 0 || limit > MAX_LIMIT) {
      throw new AgentToolException("INVALID_ARGUMENTS", "limit must be between 1 and " + MAX_LIMIT);
    }
    List<String> merchantScopes =
        actor.merchantScopes().stream().filter(scope -> !scope.equals("*")).toList();
    if (merchantScopes.size() != 1) {
      throw new AgentToolException(
          "INVALID_MERCHANT_SCOPE", "Runbook search requires one merchant scope");
    }
    List<ChunkMatch> matches = knowledgeBase.search(query, limit, merchantScopes.getFirst());

    List<Map<String, Object>> hits =
        matches.stream()
            .map(match -> {
              Map<String, Object> hit = new LinkedHashMap<>();
              hit.put("documentId", match.chunk().documentId());
              hit.put("source", match.chunk().source());
              hit.put("chunkId", match.chunk().id());
              hit.put("score", Math.round(match.score() * 1000.0) / 1000.0);
              hit.put("excerpt", excerpt(match.chunk().text()));
              return hit;
            })
            .toList();
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("query", query);
    result.put("hits", hits);
    result.put("hitCount", hits.size());
    return result;
  }

  private static String excerpt(String text) {
    return text.length() <= EXCERPT_CHARS ? text : text.substring(0, EXCERPT_CHARS) + "…";
  }
}
