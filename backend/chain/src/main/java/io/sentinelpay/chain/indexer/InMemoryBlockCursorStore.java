package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Process-local cursor adapter for deterministic indexing tests. */
public final class InMemoryBlockCursorStore implements BlockCursorStore {
  private final ConcurrentHashMap<ChainId, BlockCursor> cursors = new ConcurrentHashMap<>();

  @Override
  public Optional<BlockCursor> load(ChainId chainId) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    return Optional.ofNullable(cursors.get(chainId));
  }

  @Override
  public void save(BlockCursor cursor) {
    Objects.requireNonNull(cursor, "Cursor must not be null");
    cursors.put(cursor.chainId(), cursor);
  }
}
