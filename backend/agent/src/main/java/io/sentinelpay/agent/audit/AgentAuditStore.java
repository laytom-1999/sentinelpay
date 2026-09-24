package io.sentinelpay.agent.audit;

import java.util.List;

/** Audit persistence port; the PostgreSQL adapter arrives with the persistence work. */
public interface AgentAuditStore {
  void append(AgentAuditEntry entry);

  List<AgentAuditEntry> entries();
}
