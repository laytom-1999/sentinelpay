package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.Objects;

/** Durable scan position including the prior canonical header required for continuity checks. */
public record BlockCursor(ChainId chainId, BigInteger nextBlock, BlockHeader lastProcessedBlock) {
  public BlockCursor {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(nextBlock, "Next block must not be null");
    if (nextBlock.signum() < 0) {
      throw new IllegalArgumentException("Next block must not be negative");
    }
    if (lastProcessedBlock == null && nextBlock.signum() != 0) {
      throw new IllegalArgumentException("A non-initial cursor requires its last processed block");
    }
    if (lastProcessedBlock != null) {
      if (!chainId.equals(lastProcessedBlock.chainId())) {
        throw new IllegalArgumentException("Cursor and last processed block must use the same chain");
      }
      if (!nextBlock.equals(lastProcessedBlock.number().add(BigInteger.ONE))) {
        throw new IllegalArgumentException("Cursor must continue immediately after its last processed block");
      }
    }
  }

  public static BlockCursor initial(ChainId chainId) {
    return new BlockCursor(chainId, BigInteger.ZERO, null);
  }

  public static BlockCursor after(BlockHeader block) {
    Objects.requireNonNull(block, "Block must not be null");
    return new BlockCursor(block.chainId(), block.number().add(BigInteger.ONE), block);
  }
}
