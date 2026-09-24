package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;

/** Persistence port for canonical headers and retained non-canonical history. */
public interface CanonicalBlockStore {
  Optional<BlockHeader> findCanonicalByNumber(ChainId chainId, BigInteger blockNumber);

  Optional<BlockHeader> findCanonicalByHash(ChainId chainId, String blockHash);

  void upsertCanonical(BlockHeader header);

  List<BlockHeader> markNonCanonicalAfter(ChainId chainId, BigInteger blockNumber);
}
