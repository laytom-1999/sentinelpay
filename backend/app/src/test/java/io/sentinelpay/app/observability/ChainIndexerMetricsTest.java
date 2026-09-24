package io.sentinelpay.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.sentinelpay.chain.indexer.BlockCursor;
import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ChainIndexerMetricsTest {
  @Test
  void reportsOnlySafeUnprocessedBlocks() {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    ChainIndexerMetrics metrics = new ChainIndexerMetrics(registry);
    ChainId chainId = new ChainId(31_337);
    BlockHeader lastProcessed =
        new BlockHeader(chainId, BigInteger.valueOf(12), hash("12"), hash("11"));

    metrics.update(
        BigInteger.valueOf(20),
        Optional.of(BlockCursor.after(lastProcessed)),
        2);

    assertEquals(6, metrics.lagBlocks());
    assertEquals(
        6.0,
        registry.get(ChainIndexerMetrics.LAG_BLOCKS_METRIC).gauge().value());
  }

  private static String hash(String octet) {
    return "0x" + octet.repeat(32);
  }
}
