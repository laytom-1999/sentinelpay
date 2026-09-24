package io.sentinelpay.chain.indexer;

import java.math.BigInteger;
import java.util.Objects;
import java.util.Optional;

/** Calculates bounded scan ranges ending below the configured confirmation buffer. */
public final class SafeBlockRangePlanner {
  private final int confirmationBuffer;
  private final int maximumBatchSize;

  public SafeBlockRangePlanner(int confirmationBuffer, int maximumBatchSize) {
    if (confirmationBuffer < 0) {
      throw new IllegalArgumentException("Confirmation buffer must not be negative");
    }
    if (maximumBatchSize <= 0) {
      throw new IllegalArgumentException("Maximum batch size must be positive");
    }
    this.confirmationBuffer = confirmationBuffer;
    this.maximumBatchSize = maximumBatchSize;
  }

  public Optional<BlockRange> nextRange(BlockCursor cursor, BigInteger latestBlock) {
    Objects.requireNonNull(cursor, "Cursor must not be null");
    Objects.requireNonNull(latestBlock, "Latest block must not be null");
    if (latestBlock.signum() < 0) {
      throw new IllegalArgumentException("Latest block must not be negative");
    }
    BigInteger safeHead = latestBlock.subtract(BigInteger.valueOf(confirmationBuffer));
    if (safeHead.signum() < 0 || cursor.nextBlock().compareTo(safeHead) > 0) {
      return Optional.empty();
    }
    BigInteger batchEnd = cursor.nextBlock().add(BigInteger.valueOf(maximumBatchSize - 1L));
    return Optional.of(new BlockRange(cursor.nextBlock(), safeHead.min(batchEnd)));
  }
}
