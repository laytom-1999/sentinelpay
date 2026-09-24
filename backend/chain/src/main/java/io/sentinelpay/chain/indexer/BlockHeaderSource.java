package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.Optional;

/** Read-only RPC boundary for block header lookup by canonical height or hash. */
public interface BlockHeaderSource {
  BlockHeader byNumber(ChainId chainId, BigInteger blockNumber);

  Optional<BlockHeader> byHash(ChainId chainId, String blockHash);
}
