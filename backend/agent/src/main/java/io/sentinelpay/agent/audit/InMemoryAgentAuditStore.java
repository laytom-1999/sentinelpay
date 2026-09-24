package io.sentinelpay.agent.audit;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Local process adapter used until the PostgreSQL audit adapter is introduced. */
public final class InMemoryAgentAuditStore implements AgentAuditStore {
  private final List<AgentAuditEntry> entries = new CopyOnWriteArrayList<>();

  @Override
  public void append(AgentAuditEntry entry) {
    entries.add(entry);
  }

  @Override
  public List<AgentAuditEntry> entries() {
    return List.copyOf(entries);
  }
}
