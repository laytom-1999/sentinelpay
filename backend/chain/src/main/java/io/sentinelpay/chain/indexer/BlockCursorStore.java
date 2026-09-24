package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.util.Optional;

/** Persistence port for restart-safe block indexing positions. */
public interface BlockCursorStore {
  Optional<BlockCursor> load(ChainId chainId);

  void save(BlockCursor cursor);
}
