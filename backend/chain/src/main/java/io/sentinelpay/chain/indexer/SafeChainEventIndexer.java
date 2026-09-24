package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One bounded, restart-safe scan iteration. It never changes a payment aggregate; that projection
 * is intentionally a later, separately authorized concern.
 */
public final class SafeChainEventIndexer {
  private final SafeBlockRangePlanner rangePlanner;
  private final BlockCursorStore cursors;
  private final BlockHeaderSource headers;
  private final ChainLogSource logs;
  private final PaymentRouterEventParser parser;
  private final ChainEventStore events;
  private final CanonicalBlockTracker canonicalBlocks;
  private final List<ChainRangeProcessor> rangeProcessors;

  public SafeChainEventIndexer(
      SafeBlockRangePlanner rangePlanner,
      BlockCursorStore cursors,
      BlockHeaderSource headers,
      ChainLogSource logs,
      PaymentRouterEventParser parser,
      ChainEventStore events,
      CanonicalBlockTracker canonicalBlocks) {
    this(rangePlanner, cursors, headers, logs, parser, events, canonicalBlocks, List.of());
  }

  public SafeChainEventIndexer(
      SafeBlockRangePlanner rangePlanner,
      BlockCursorStore cursors,
      BlockHeaderSource headers,
      ChainLogSource logs,
      PaymentRouterEventParser parser,
      ChainEventStore events,
      CanonicalBlockTracker canonicalBlocks,
      List<ChainRangeProcessor> rangeProcessors) {
    this.rangePlanner = Objects.requireNonNull(rangePlanner, "Range planner must not be null");
    this.cursors = Objects.requireNonNull(cursors, "Cursor store must not be null");
    this.headers = Objects.requireNonNull(headers, "Block header source must not be null");
    this.logs = Objects.requireNonNull(logs, "Chain log source must not be null");
    this.parser = Objects.requireNonNull(parser, "PaymentRouter parser must not be null");
    this.events = Objects.requireNonNull(events, "Chain event store must not be null");
    this.canonicalBlocks =
        Objects.requireNonNull(canonicalBlocks, "Canonical block tracker must not be null");
    this.rangeProcessors =
        List.copyOf(Objects.requireNonNull(rangeProcessors, "Range processors must not be null"));
  }

  public IndexingRunResult indexNext(ChainId chainId, BigInteger latestBlock) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    BlockCursor cursor = cursors.load(chainId).orElseGet(() -> BlockCursor.initial(chainId));
    return rangePlanner
        .nextRange(cursor, latestBlock)
        .map(range -> indexRange(chainId, cursor, range))
        .orElseGet(IndexingRunResult::idle);
  }

  private IndexingRunResult indexRange(ChainId chainId, BlockCursor cursor, BlockRange range) {
    Map<BigInteger, BlockHeader> headersByNumber = new HashMap<>();
    BlockHeader lastHeader = null;
    for (BigInteger number = range.fromInclusive(); number.compareTo(range.toInclusive()) <= 0; number = number.add(BigInteger.ONE)) {
      BlockHeader header = headers.byNumber(chainId, number);
      if (!chainId.equals(header.chainId()) || !number.equals(header.number())) {
        throw new IllegalStateException("Block header source returned an unexpected block");
      }
      BlockObservation observation = canonicalBlocks.observe(header);
      if (observation.reorg().isPresent()) {
        ReorgResolution reorg = observation.reorg().orElseThrow();
        cursors.save(BlockCursor.after(reorg.commonAncestor()));
        return new IndexingRunResult(java.util.Optional.of(range), 0, 0, java.util.Optional.of(reorg));
      }
      headersByNumber.put(number, header);
      lastHeader = header;
    }

    Counters counters = new Counters();
    List<RawChainLog> rawLogs =
        logs.findLogs(chainId, range, parser.paymentRouterAddress(), parser.paymentExecutedTopic());
    for (RawChainLog rawLog : rawLogs) {
      PaymentExecutedEvent event = parser.parse(rawLog).orElse(null);
      if (event == null) {
        continue;
      }
      BlockHeader header = headersByNumber.get(event.blockNumber());
      if (header == null) {
        throw new IllegalStateException("Log is outside the indexed block range");
      }
      if (events.recordIfAbsent(event.indexedEvent(header))) {
        counters.incrementNewEvents();
      } else {
        counters.incrementDuplicateEvents();
      }
    }
    Map<BigInteger, BlockHeader> immutableHeaders = Map.copyOf(headersByNumber);
    rangeProcessors.forEach(processor -> processor.process(chainId, range, immutableHeaders));
    cursors.save(BlockCursor.after(Objects.requireNonNull(lastHeader, "Indexed range has no headers")));
    return new IndexingRunResult(
        java.util.Optional.of(range), counters.newEvents(), counters.duplicateEvents(), java.util.Optional.empty());
  }

  private static final class Counters {
    private int newEvents;
    private int duplicateEvents;

    void incrementNewEvents() {
      newEvents++;
    }

    void incrementDuplicateEvents() {
      duplicateEvents++;
    }

    int newEvents() {
      return newEvents;
    }

    int duplicateEvents() {
      return duplicateEvents;
    }
  }
}
