package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;

/** Visible reorganization evidence and the first height that must be rescanned. */
public record ReorgResolution(
    ChainId chainId,
    BlockHeader commonAncestor,
    List<BlockHeader> orphanedBlocks,
    BigInteger rescanFromBlock) {
  public ReorgResolution {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(commonAncestor, "Common ancestor must not be null");
    Objects.requireNonNull(orphanedBlocks, "Orphaned blocks must not be null");
    Objects.requireNonNull(rescanFromBlock, "Rescan start must not be null");
    if (!chainId.equals(commonAncestor.chainId())
        || !rescanFromBlock.equals(commonAncestor.number().add(BigInteger.ONE))) {
      throw new IllegalArgumentException("Reorg evidence must resume immediately after its common ancestor");
    }
    orphanedBlocks = List.copyOf(orphanedBlocks);
  }
}
