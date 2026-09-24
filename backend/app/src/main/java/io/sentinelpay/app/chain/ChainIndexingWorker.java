package io.sentinelpay.app.chain;

import io.sentinelpay.app.observability.ChainIndexerMetrics;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.chain.indexer.BlockCursorStore;
import io.sentinelpay.chain.indexer.IndexingRunResult;
import io.sentinelpay.chain.indexer.SafeChainEventIndexer;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.funds.WithdrawalService;
import io.sentinelpay.payment.PaymentReorgProjectionService;
import java.io.IOException;
import java.math.BigInteger;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.web3j.protocol.Web3j;

/** Advances one bounded index range per tick and projects any detected reorg into payments. */
final class ChainIndexingWorker {
  private static final Logger LOG = LoggerFactory.getLogger(ChainIndexingWorker.class);

  private final SafeChainEventIndexer indexer;
  private final PaymentReorgProjectionService reorgProjection;
  private final Supplier<BigInteger> latestBlocks;
  private final ChainId chainId;
  private final BlockCursorStore cursors;
  private final ChainIndexerMetrics metrics;
  private final OperationalObservation observations;
  private final int confirmationBuffer;
  private final DepositService deposits;
  private final int finalityConfirmations;
  private final WithdrawalService withdrawals;

  ChainIndexingWorker(
      SafeChainEventIndexer indexer,
      PaymentReorgProjectionService reorgProjection,
      Web3j web3j,
      ChainId chainId,
      BlockCursorStore cursors,
      ChainIndexerMetrics metrics,
      OperationalObservation observations,
      int confirmationBuffer) {
    this(
        indexer,
        reorgProjection,
        () -> latestBlock(web3j),
        chainId,
        cursors,
        metrics,
        observations,
        confirmationBuffer,
        null,
        1,
        null);
  }

  ChainIndexingWorker(
      SafeChainEventIndexer indexer,
      PaymentReorgProjectionService reorgProjection,
      Web3j web3j,
      ChainId chainId,
      BlockCursorStore cursors,
      ChainIndexerMetrics metrics,
      OperationalObservation observations,
      int confirmationBuffer,
      DepositService deposits,
      int finalityConfirmations) {
    this(
        indexer,
        reorgProjection,
        () -> latestBlock(web3j),
        chainId,
        cursors,
        metrics,
        observations,
        confirmationBuffer,
        deposits,
        finalityConfirmations,
        null);
  }

  ChainIndexingWorker(
      SafeChainEventIndexer indexer,
      PaymentReorgProjectionService reorgProjection,
      Web3j web3j,
      ChainId chainId,
      BlockCursorStore cursors,
      ChainIndexerMetrics metrics,
      OperationalObservation observations,
      int confirmationBuffer,
      DepositService deposits,
      int finalityConfirmations,
      WithdrawalService withdrawals) {
    this(
        indexer,
        reorgProjection,
        () -> latestBlock(web3j),
        chainId,
        cursors,
        metrics,
        observations,
        confirmationBuffer,
        deposits,
        finalityConfirmations,
        withdrawals);
  }

  ChainIndexingWorker(
      SafeChainEventIndexer indexer,
      PaymentReorgProjectionService reorgProjection,
      Supplier<BigInteger> latestBlocks,
      ChainId chainId,
      BlockCursorStore cursors,
      ChainIndexerMetrics metrics,
      OperationalObservation observations,
      int confirmationBuffer) {
    this(
        indexer,
        reorgProjection,
        latestBlocks,
        chainId,
        cursors,
        metrics,
        observations,
        confirmationBuffer,
        null,
        1,
        null);
  }

  ChainIndexingWorker(
      SafeChainEventIndexer indexer,
      PaymentReorgProjectionService reorgProjection,
      Supplier<BigInteger> latestBlocks,
      ChainId chainId,
      BlockCursorStore cursors,
      ChainIndexerMetrics metrics,
      OperationalObservation observations,
      int confirmationBuffer,
      DepositService deposits,
      int finalityConfirmations) {
    this(
        indexer,
        reorgProjection,
        latestBlocks,
        chainId,
        cursors,
        metrics,
        observations,
        confirmationBuffer,
        deposits,
        finalityConfirmations,
        null);
  }

  ChainIndexingWorker(
      SafeChainEventIndexer indexer,
      PaymentReorgProjectionService reorgProjection,
      Supplier<BigInteger> latestBlocks,
      ChainId chainId,
      BlockCursorStore cursors,
      ChainIndexerMetrics metrics,
      OperationalObservation observations,
      int confirmationBuffer,
      DepositService deposits,
      int finalityConfirmations,
      WithdrawalService withdrawals) {
    this.indexer = Objects.requireNonNull(indexer, "Chain indexer must not be null");
    this.reorgProjection =
        Objects.requireNonNull(reorgProjection, "Reorg projection must not be null");
    this.latestBlocks = Objects.requireNonNull(latestBlocks, "Latest block source must not be null");
    this.chainId = Objects.requireNonNull(chainId, "Chain ID must not be null");
    this.cursors = Objects.requireNonNull(cursors, "Cursor store must not be null");
    this.metrics = Objects.requireNonNull(metrics, "Indexer metrics must not be null");
    this.observations = Objects.requireNonNull(observations, "Observations must not be null");
    if (confirmationBuffer < 0) {
      throw new IllegalArgumentException("Confirmation buffer must not be negative");
    }
    this.confirmationBuffer = confirmationBuffer;
    this.deposits = deposits;
    if (finalityConfirmations <= 0) {
      throw new IllegalArgumentException("Finality confirmations must be positive");
    }
    this.finalityConfirmations = finalityConfirmations;
    this.withdrawals = withdrawals;
  }

  @Scheduled(fixedDelayString = "${sentinelpay.indexer.poll-delay-ms:1000}")
  void indexNextRange() {
    observations.observe(
        "sentinelpay.chain.index",
        "scan",
        () -> {
          BigInteger latestBlock = latestBlocks.get();
          IndexingRunResult result = indexer.indexNext(chainId, latestBlock);
          metrics.update(latestBlock, cursors.load(chainId), confirmationBuffer);
          result
              .reorg()
              .ifPresent(
                  reorg -> {
                    int changed = reorgProjection.project(reorg);
                    LOG.warn(
                        "Projected chain reorg chainId={} orphanedBlocks={} changedPayments={}",
                        chainId.value(),
                        reorg.orphanedBlocks().size(),
                        changed);
                    if (deposits != null) {
                      int reversed = deposits.handleReorg(reorg);
                      LOG.warn(
                          "Projected deposit reorg chainId={} reversedDeposits={}",
                          chainId.value(),
                          reversed);
                    }
                    if (withdrawals != null) {
                      int changedWithdrawals = withdrawals.handleReorg(reorg);
                      LOG.warn(
                          "Projected withdrawal reorg chainId={} changedWithdrawals={}",
                          chainId.value(),
                          changedWithdrawals);
                    }
                  });
          if (deposits != null) {
            int credited =
                deposits.creditFinalized(chainId, latestBlock, finalityConfirmations);
            if (credited > 0) {
              LOG.info(
                  "Credited finalized ERC20 deposits chainId={} count={}",
                  chainId.value(),
                  credited);
            }
          }
        });
  }

  private static BigInteger latestBlock(Web3j web3j) {
    Objects.requireNonNull(web3j, "Web3j client must not be null");
    try {
      return web3j.ethBlockNumber().send().getBlockNumber();
    } catch (IOException exception) {
      throw new IllegalStateException("Unable to read the latest block for chain indexing", exception);
    }
  }
}
