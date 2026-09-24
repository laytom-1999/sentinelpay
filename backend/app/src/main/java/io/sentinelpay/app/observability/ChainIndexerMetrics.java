package io.sentinelpay.app.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.sentinelpay.chain.indexer.BlockCursor;
import java.math.BigInteger;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/** Stores the latest bounded-scan backlog without performing RPC calls from a scrape thread. */
public final class ChainIndexerMetrics {
  public static final String LAG_BLOCKS_METRIC = "sentinelpay.indexer.lag.blocks";

  private final AtomicLong lagBlocks = new AtomicLong();

  public ChainIndexerMetrics(MeterRegistry meterRegistry) {
    Gauge.builder(LAG_BLOCKS_METRIC, lagBlocks, AtomicLong::get)
        .description("Safe chain blocks not yet processed by the indexer")
        .register(Objects.requireNonNull(meterRegistry, "Meter registry must not be null"));
  }

  public void update(
      BigInteger latestBlock, Optional<BlockCursor> cursor, int confirmationBuffer) {
    Objects.requireNonNull(latestBlock, "Latest block must not be null");
    Objects.requireNonNull(cursor, "Cursor must not be null");
    if (confirmationBuffer < 0) {
      throw new IllegalArgumentException("Confirmation buffer must not be negative");
    }
    BigInteger safeHead = latestBlock.subtract(BigInteger.valueOf(confirmationBuffer));
    BigInteger nextBlock = cursor.map(BlockCursor::nextBlock).orElse(BigInteger.ZERO);
    BigInteger lag = safeHead.subtract(nextBlock).add(BigInteger.ONE).max(BigInteger.ZERO);
    lagBlocks.set(lag.min(BigInteger.valueOf(Long.MAX_VALUE)).longValueExact());
  }

  long lagBlocks() {
    return lagBlocks.get();
  }
}
