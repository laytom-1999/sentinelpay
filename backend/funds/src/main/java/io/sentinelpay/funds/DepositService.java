package io.sentinelpay.funds;

import io.sentinelpay.chain.indexer.Erc20TransferEvent;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.payment.TransactionRunner;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Idempotent deposit orchestration: observe, wait for finality, post, and reverse on reorg. */
public final class DepositService {
  private final AssetRegistry assets;
  private final DepositAddressRegistry addresses;
  private final FundsStore store;
  private final FundsEventRecorder events;
  private final TransactionRunner transactions;
  private final Clock clock;

  public DepositService(
      AssetRegistry assets,
      DepositAddressRegistry addresses,
      FundsStore store,
      Clock clock) {
    this(assets, addresses, store, FundsEventRecorder.noop(), TransactionRunner.direct(), clock);
  }

  public DepositService(
      AssetRegistry assets,
      DepositAddressRegistry addresses,
      FundsStore store,
      FundsEventRecorder events,
      TransactionRunner transactions,
      Clock clock) {
    this.assets = Objects.requireNonNull(assets, "Asset registry must not be null");
    this.addresses = Objects.requireNonNull(addresses, "Address registry must not be null");
    this.store = Objects.requireNonNull(store, "Funds store must not be null");
    this.events = Objects.requireNonNull(events, "Funds event recorder must not be null");
    this.transactions = Objects.requireNonNull(transactions, "Transaction runner must not be null");
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  /** Returns empty for a zero-value, unregistered token, or unregistered recipient. */
  public Optional<Deposit> detect(Erc20TransferEvent transfer) {
    Objects.requireNonNull(transfer, "Transfer event must not be null");
    if (transfer.amount().signum() <= 0) {
      return Optional.empty();
    }
    Asset asset =
        assets.find(transfer.key().chainId(), transfer.tokenAddress()).filter(Asset::enabled).orElse(null);
    DepositAddress address =
        addresses.find(transfer.key().chainId(), transfer.recipient()).orElse(null);
    if (asset == null || address == null) {
      return Optional.empty();
    }
    Instant now = clock.instant();
    Deposit detected = Deposit.detected(asset, address, transfer, now);
    return transactions.required(
        () -> {
          if (store.recordDepositIfAbsent(detected)) {
            events.recordDeposit(detected, OutboxEventType.DEPOSIT_DETECTED_V1, now);
            return Optional.of(detected);
          }
          return store.findDeposit(detected.id());
        });
  }

  /** Marks an observed canonical log as awaiting configured finality. */
  public synchronized Optional<Deposit> markConfirming(UUID depositId) {
    Instant now = clock.instant();
    return transactions.required(
        () ->
            store
                .findDepositForUpdate(depositId)
                .map(
                    current -> {
                      Deposit confirming = current.confirming(now);
                      if (confirming != current) {
                        store.saveDeposit(confirming);
                      }
                      return confirming;
                    }));
  }

  /** Credits every eligible canonical deposit exactly once and returns the number changed. */
  public int creditFinalized(ChainId chainId, BigInteger latestBlock, int requiredConfirmations) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(latestBlock, "Latest block must not be null");
    if (requiredConfirmations <= 0) {
      throw new IllegalArgumentException("Required confirmations must be positive");
    }
    BigInteger maximumBlock =
        latestBlock.subtract(BigInteger.valueOf(requiredConfirmations - 1L));
    if (maximumBlock.signum() < 0) {
      return 0;
    }
    int changed = 0;
    for (Deposit candidate : store.findPendingDeposits(chainId, maximumBlock)) {
      if (creditOne(candidate.id(), maximumBlock)) {
        changed++;
      }
    }
    return changed;
  }

  /** Reverses credited orphaned deposits and leaves both original and reversal journals visible. */
  public int handleReorg(ReorgResolution reorg) {
    Objects.requireNonNull(reorg, "Reorg resolution must not be null");
    Set<String> hashes =
        reorg.orphanedBlocks().stream()
            .map(block -> block.hash())
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    int changed = 0;
    for (Deposit candidate : store.findDepositsByBlockHashes(reorg.chainId(), hashes)) {
      if (reverseOne(candidate.id())) {
        changed++;
      }
    }
    return changed;
  }

  private synchronized boolean creditOne(UUID depositId, BigInteger maximumBlock) {
    Instant now = clock.instant();
    return transactions.required(
        () -> {
          Deposit current = store.findDepositForUpdate(depositId).orElse(null);
          if (current == null
              || (current.status() != DepositStatus.DETECTED
                  && current.status() != DepositStatus.CONFIRMING)
              || current.blockNumber().compareTo(maximumBlock) > 0) {
            return false;
          }
          LedgerJournal journal = LedgerJournal.depositCredit(current, now);
          store.appendJournal(journal);
          Deposit credited = current.credited(journal.id(), now);
          store.saveDeposit(credited);
          events.recordDeposit(credited, OutboxEventType.DEPOSIT_CREDITED_V1, now);
          events.recordJournal(
              credited, journal, OutboxEventType.LEDGER_JOURNAL_POSTED_V1, now);
          return true;
        });
  }

  private synchronized boolean reverseOne(UUID depositId) {
    Instant now = clock.instant();
    return transactions.required(
        () -> {
          Deposit current = store.findDepositForUpdate(depositId).orElse(null);
          if (current == null
              || current.status() == DepositStatus.REVERSED
              || current.status() == DepositStatus.RECONCILIATION_REQUIRED) {
            return false;
          }
          if (current.status() == DepositStatus.DETECTED
              || current.status() == DepositStatus.CONFIRMING) {
            Deposit reversed = current.orphanedBeforeCredit(now);
            store.saveDeposit(reversed);
            events.recordDeposit(reversed, OutboxEventType.DEPOSIT_REVERSED_V1, now);
            return true;
          }
          LedgerJournal original =
              store.findJournal(current.creditJournalId()).orElse(null);
          if (original == null) {
            store.saveDeposit(current.reconciliationRequired(now));
            return true;
          }
          LedgerJournal reversal = LedgerJournal.depositReversal(current, original, now);
          store.appendJournal(reversal);
          Deposit reversed = current.reversed(reversal.id(), now);
          store.saveDeposit(reversed);
          events.recordDeposit(reversed, OutboxEventType.DEPOSIT_REVERSED_V1, now);
          events.recordJournal(
              reversed, reversal, OutboxEventType.LEDGER_JOURNAL_POSTED_V1, now);
          return true;
        });
  }
}
