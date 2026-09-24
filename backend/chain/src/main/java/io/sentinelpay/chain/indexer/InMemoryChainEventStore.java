package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Thread-safe unit-test adapter mirroring the chain_event unique key constraint. */
public final class InMemoryChainEventStore implements ChainEventStore {
  private final ConcurrentHashMap<ChainEventKey, IndexedChainEvent> events = new ConcurrentHashMap<>();

  @Override
  public boolean recordIfAbsent(IndexedChainEvent event) {
    Objects.requireNonNull(event, "Event must not be null");
    return events.putIfAbsent(event.key(), event) == null;
  }

  @Override
  public void markNonCanonical(ChainId chainId, Set<String> blockHashes) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(blockHashes, "Block hashes must not be null");
    Set<String> canonicalHashes = blockHashes.stream().map(hash -> HexValues.hash(hash, "Block hash")).collect(java.util.stream.Collectors.toUnmodifiableSet());
    events.replaceAll(
        (key, event) ->
            key.chainId().equals(chainId) && canonicalHashes.contains(event.block().hash())
                ? event.markNonCanonical()
                : event);
  }

  @Override
  public List<IndexedChainEvent> findByChainId(ChainId chainId) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    return events.values().stream().filter(event -> event.key().chainId().equals(chainId)).toList();
  }
}
