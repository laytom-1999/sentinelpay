package io.sentinelpay.app.chain;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import io.sentinelpay.app.observability.ChainIndexerMetrics;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.InMemoryBlockCursorStore;
import io.sentinelpay.chain.indexer.IndexingRunResult;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.chain.indexer.SafeChainEventIndexer;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.payment.PaymentReorgProjectionService;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ChainIndexingWorkerTest {
  @Test
  void detectedReorgIsProjectedBeforeTheNextScheduledScan() {
    ChainId chainId = new ChainId(31_337);
    BigInteger latestBlock = BigInteger.valueOf(20);
    BlockHeader ancestor =
        new BlockHeader(chainId, BigInteger.TEN, hash("11"), hash("00"));
    BlockHeader orphaned =
        new BlockHeader(chainId, BigInteger.valueOf(11), hash("22"), ancestor.hash());
    ReorgResolution reorg =
        new ReorgResolution(chainId, ancestor, List.of(orphaned), BigInteger.valueOf(11));
    IndexingRunResult result =
        new IndexingRunResult(Optional.empty(), 0, 0, Optional.of(reorg));
    SafeChainEventIndexer indexer = mock(SafeChainEventIndexer.class);
    PaymentReorgProjectionService projection = mock(PaymentReorgProjectionService.class);
    when(indexer.indexNext(chainId, latestBlock)).thenReturn(result);

    new ChainIndexingWorker(
            indexer,
            projection,
            () -> latestBlock,
            chainId,
            new InMemoryBlockCursorStore(),
            new ChainIndexerMetrics(new SimpleMeterRegistry()),
            new OperationalObservation(ObservationRegistry.NOOP),
            2)
        .indexNextRange();

    verify(indexer).indexNext(chainId, latestBlock);
    verify(projection).project(reorg);
  }

  @Test
  void depositReorgAndFinalityProjectionShareTheIndexedHead() {
    ChainId chainId = new ChainId(31_337);
    BigInteger latestBlock = BigInteger.valueOf(20);
    BlockHeader ancestor =
        new BlockHeader(chainId, BigInteger.TEN, hash("11"), hash("00"));
    BlockHeader orphaned =
        new BlockHeader(chainId, BigInteger.valueOf(11), hash("22"), ancestor.hash());
    ReorgResolution reorg =
        new ReorgResolution(chainId, ancestor, List.of(orphaned), BigInteger.valueOf(11));
    SafeChainEventIndexer indexer = mock(SafeChainEventIndexer.class);
    PaymentReorgProjectionService paymentProjection = mock(PaymentReorgProjectionService.class);
    DepositService deposits = mock(DepositService.class);
    when(indexer.indexNext(chainId, latestBlock))
        .thenReturn(new IndexingRunResult(Optional.empty(), 0, 0, Optional.of(reorg)));

    new ChainIndexingWorker(
            indexer,
            paymentProjection,
            () -> latestBlock,
            chainId,
            new InMemoryBlockCursorStore(),
            new ChainIndexerMetrics(new SimpleMeterRegistry()),
            new OperationalObservation(ObservationRegistry.NOOP),
            2,
            deposits,
            3)
        .indexNextRange();

    verify(deposits).handleReorg(reorg);
    verify(deposits).creditFinalized(chainId, latestBlock, 3);
  }

  private static String hash(String octet) {
    return "0x" + octet.repeat(32);
  }
}
