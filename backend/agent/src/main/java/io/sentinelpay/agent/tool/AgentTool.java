package io.sentinelpay.agent.tool;

import io.sentinelpay.domain.access.ActorPrincipal;
import java.util.Map;

/**
 * One restricted copilot capability. Implementations must stay read-only, return minimal fields,
 * and never expose repositories or persistence internals.
 */
public interface AgentTool {
  ToolSchema schema();

  Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments);
}
