package io.sentinelpay.chain.indexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import org.junit.jupiter.api.Test;

class SafeBlockRangePlannerTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);

  @Test
  void scansOnlyTheConfiguredSafeHeadAndCapsTheBatchSize() {
    SafeBlockRangePlanner planner = new SafeBlockRangePlanner(2, 3);

    BlockRange range =
        planner.nextRange(BlockCursor.initial(CHAIN_ID), BigInteger.TEN).orElseThrow();

    assertEquals(BigInteger.ZERO, range.fromInclusive());
    assertEquals(BigInteger.valueOf(2), range.toInclusive());
  }

  @Test
  void waitsWhenTheCursorHasAlreadyPassedTheSafeHead() {
    SafeBlockRangePlanner planner = new SafeBlockRangePlanner(2, 100);
    BlockHeader block = header(8, "a", "9");

    assertTrue(planner.nextRange(BlockCursor.after(block), BigInteger.TEN).isEmpty());
  }

  private static BlockHeader header(long number, String hashNibble, String parentNibble) {
    return new BlockHeader(CHAIN_ID, BigInteger.valueOf(number), hash(hashNibble), hash(parentNibble));
  }

  private static String hash(String nibble) {
    return "0x" + nibble.repeat(64);
  }
}
