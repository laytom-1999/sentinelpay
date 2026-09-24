package io.sentinelpay.chain.indexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ChainEventIndexingTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress ROUTER =
      EvmAddress.parse("0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");

  @Test
  void duplicateLogsAreRecordedOnlyOnce() {
    InMemoryChainEventStore events = new InMemoryChainEventStore();
    IndexedChainEvent event = event(2, "a", "b");

    assertTrue(events.recordIfAbsent(event));
    assertFalse(events.recordIfAbsent(event));
    assertEquals(1, events.findByChainId(CHAIN_ID).size());
    assertTrue(events.findByChainId(CHAIN_ID).getFirst().canonical());
  }

  @Test
  void scansAnOutOfOrderBatchAndAdvancesTheCursorAfterAllHeadersAreContinuous() {
    InMemoryBlockCursorStore cursors = new InMemoryBlockCursorStore();
    InMemoryChainEventStore events = new InMemoryChainEventStore();
    InMemoryCanonicalBlockStore blocks = new InMemoryCanonicalBlockStore();
    BlockHeader block0 = header(0, "0", "f");
    BlockHeader block1 = header(1, "1", "0");
    BlockHeader block2 = header(2, "2", "1");
    BlockHeader block3 = header(3, "3", "2");
    Map<BigInteger, BlockHeader> headers =
        Map.of(
            block0.number(), block0,
            block1.number(), block1,
            block2.number(), block2,
            block3.number(), block3);
    PaymentRouterEventParser parser = new PaymentRouterEventParser(ROUTER);
    SafeChainEventIndexer indexer =
        new SafeChainEventIndexer(
            new SafeBlockRangePlanner(0, 10),
            cursors,
            new MapBackedHeaderSource(headers),
            (chainId, range, contractAddress, topic) ->
                List.of(rawLog(parser, 2, "b"), rawLog(parser, 1, "c")),
            parser,
            events,
            new CanonicalBlockTracker(blocks, events, new MapBackedHeaderSource(headers)));

    IndexingRunResult result = indexer.indexNext(CHAIN_ID, BigInteger.valueOf(3));

    assertEquals(2, result.newEvents());
    assertFalse(result.rescanRequired());
    assertEquals(BigInteger.valueOf(4), cursors.load(CHAIN_ID).orElseThrow().nextBlock());
    assertEquals(2, events.findByChainId(CHAIN_ID).size());
  }

  @Test
  void parentHashBreakRollsBackOrphanedEventsAndRequestsARescanFromTheCommonAncestor() {
    InMemoryChainEventStore events = new InMemoryChainEventStore();
    InMemoryCanonicalBlockStore blocks = new InMemoryCanonicalBlockStore();
    BlockHeader block0 = header(0, "0", "f");
    BlockHeader block1 = header(1, "1", "0");
    BlockHeader oldBlock2 = header(2, "2", "1");
    BlockHeader replacementBlock2 = header(2, "a", "1");
    BlockHeader replacementBlock3 = header(3, "b", "a");
    MapBackedHeaderSource source =
        new MapBackedHeaderSource(
            Map.of(
                block0.number(), block0,
                block1.number(), block1,
                oldBlock2.number(), oldBlock2),
            Map.of(replacementBlock2.hash(), replacementBlock2));
    CanonicalBlockTracker tracker = new CanonicalBlockTracker(blocks, events, source);
    tracker.observe(block0);
    tracker.observe(block1);
    tracker.observe(oldBlock2);
    events.recordIfAbsent(event(2, "2", "d"));

    BlockObservation observation = tracker.observe(replacementBlock3);

    ReorgResolution reorg = observation.reorg().orElseThrow();
    assertEquals(block1, reorg.commonAncestor());
    assertEquals(List.of(oldBlock2), reorg.orphanedBlocks());
    assertFalse(events.findByChainId(CHAIN_ID).getFirst().canonical());
    assertEquals(BigInteger.valueOf(2), reorg.rescanFromBlock());
    assertEquals(replacementBlock2, blocks.findCanonicalByNumber(CHAIN_ID, BigInteger.valueOf(2)).orElseThrow());
    assertEquals(replacementBlock3, blocks.findCanonicalByNumber(CHAIN_ID, BigInteger.valueOf(3)).orElseThrow());
  }

  private static IndexedChainEvent event(long blockNumber, String blockHashNibble, String txHashNibble) {
    return new IndexedChainEvent(
        new ChainEventKey(CHAIN_ID, new TransactionHash(hash(txHashNibble)), BigInteger.ZERO),
        header(blockNumber, blockHashNibble, "1"),
        ROUTER,
        "PAYMENT_EXECUTED",
        hash("e"),
        true);
  }

  private static RawChainLog rawLog(PaymentRouterEventParser parser, long logIndex, String txHashNibble) {
    EvmAddress payer = EvmAddress.parse("0x1111111111111111111111111111111111111111");
    EvmAddress token = EvmAddress.parse("0x2222222222222222222222222222222222222222");
    EvmAddress recipient = EvmAddress.parse("0x3333333333333333333333333333333333333333");
    return new RawChainLog(
        CHAIN_ID,
        new TransactionHash(hash(txHashNibble)),
        BigInteger.valueOf(logIndex),
        BigInteger.valueOf(logIndex),
        hash(Long.toHexString(logIndex)),
        ROUTER,
        List.of(parser.paymentExecutedTopic(), topic(payer), topic(token), topic(recipient)),
        String.format("0x%064x%s", BigInteger.ONE, hash("e").substring(2)));
  }

  private static BlockHeader header(long number, String hashNibble, String parentNibble) {
    return new BlockHeader(CHAIN_ID, BigInteger.valueOf(number), hash(hashNibble), hash(parentNibble));
  }

  private static String topic(EvmAddress address) {
    return "0x" + "0".repeat(24) + address.canonical().substring(2);
  }

  private static String hash(String nibble) {
    return "0x" + nibble.repeat(64);
  }

  private static final class MapBackedHeaderSource implements BlockHeaderSource {
    private final Map<BigInteger, BlockHeader> headersByNumber;
    private final Map<String, BlockHeader> headersByHash;

    private MapBackedHeaderSource(Map<BigInteger, BlockHeader> headersByNumber) {
      this(headersByNumber, Map.of());
    }

    private MapBackedHeaderSource(
        Map<BigInteger, BlockHeader> headersByNumber, Map<String, BlockHeader> headersByHash) {
      this.headersByNumber = headersByNumber;
      this.headersByHash = headersByHash;
    }

    @Override
    public BlockHeader byNumber(ChainId chainId, BigInteger blockNumber) {
      return Optional.ofNullable(headersByNumber.get(blockNumber)).orElseThrow();
    }

    @Override
    public Optional<BlockHeader> byHash(ChainId chainId, String blockHash) {
      return Optional.ofNullable(headersByHash.get(blockHash));
    }
  }
}
