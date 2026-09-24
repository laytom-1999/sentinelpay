package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.util.List;
import java.util.Set;

/** Persistence port for idempotent event observations and canonicality rollback. */
public interface ChainEventStore {
  boolean recordIfAbsent(IndexedChainEvent event);

  void markNonCanonical(ChainId chainId, Set<String> blockHashes);

  List<IndexedChainEvent> findByChainId(ChainId chainId);
}
