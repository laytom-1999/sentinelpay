package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.Map;

/** Extends one canonical index range without owning the shared block cursor. */
@FunctionalInterface
public interface ChainRangeProcessor {
  void process(
      ChainId chainId, BlockRange range, Map<BigInteger, BlockHeader> canonicalHeadersByNumber);
}
