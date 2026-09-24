package io.sentinelpay.funds;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Thread-safe in-memory adapter mirroring the PostgreSQL uniqueness and append-only rules. */
public final class InMemoryFundsStore implements FundsStore {
  private final Map<UUID, Deposit> deposits = new LinkedHashMap<>();
  private final Map<String, UUID> depositBusinessKeys = new HashMap<>();
  private final Map<UUID, LedgerJournal> journals = new LinkedHashMap<>();
  private final Map<String, UUID> journalBusinessKeys = new HashMap<>();
  private final Map<UUID, UUID> reversalsByOriginal = new HashMap<>();

  @Override
  public synchronized boolean recordDepositIfAbsent(Deposit deposit) {
    UUID existing = depositBusinessKeys.get(deposit.businessKey());
    if (existing != null) {
      return false;
    }
    deposits.put(deposit.id(), deposit);
    depositBusinessKeys.put(deposit.businessKey(), deposit.id());
    return true;
  }

  @Override
  public synchronized Optional<Deposit> findDeposit(UUID depositId) {
    return Optional.ofNullable(deposits.get(depositId));
  }

  @Override
  public synchronized Optional<Deposit> findDepositForUpdate(UUID depositId) {
    return findDeposit(depositId);
  }

  @Override
  public synchronized List<Deposit> findDepositsByMerchant(MerchantId merchantId) {
    return deposits.values().stream()
        .filter(deposit -> deposit.merchantId().equals(merchantId))
        .sorted(Comparator.comparing(Deposit::detectedAt).reversed())
        .toList();
  }

  @Override
  public synchronized List<Deposit> findPendingDeposits(
      ChainId chainId, BigInteger maximumBlockNumber) {
    return deposits.values().stream()
        .filter(deposit -> deposit.eventKey().chainId().equals(chainId))
        .filter(
            deposit ->
                deposit.status() == DepositStatus.DETECTED
                    || deposit.status() == DepositStatus.CONFIRMING)
        .filter(deposit -> deposit.blockNumber().compareTo(maximumBlockNumber) <= 0)
        .toList();
  }

  @Override
  public synchronized List<Deposit> findDepositsByBlockHashes(
      ChainId chainId, Set<String> blockHashes) {
    Set<String> normalized =
        blockHashes.stream()
            .map(hash -> hash.toLowerCase(Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    return deposits.values().stream()
        .filter(deposit -> deposit.eventKey().chainId().equals(chainId))
        .filter(deposit -> normalized.contains(deposit.blockHash()))
        .toList();
  }

  @Override
  public synchronized void saveDeposit(Deposit deposit) {
    if (!deposits.containsKey(deposit.id())) {
      throw new IllegalStateException("Cannot update an unknown deposit");
    }
    deposits.put(deposit.id(), deposit);
  }

  @Override
  public synchronized void appendJournal(LedgerJournal journal) {
    UUID existing = journalBusinessKeys.get(journal.businessKey());
    if (existing != null) {
      if (!existing.equals(journal.id())) {
        throw new IllegalStateException("Journal business key was already posted");
      }
      return;
    }
    if (journal.originalJournalId() != null) {
      if (!journals.containsKey(journal.originalJournalId())) {
        throw new IllegalStateException("Reversal refers to an unknown original journal");
      }
      if (reversalsByOriginal.putIfAbsent(journal.originalJournalId(), journal.id()) != null) {
        throw new IllegalStateException("Original journal was already reversed");
      }
    }
    journals.put(journal.id(), journal);
    journalBusinessKeys.put(journal.businessKey(), journal.id());
  }

  @Override
  public synchronized Optional<LedgerJournal> findJournal(UUID journalId) {
    return Optional.ofNullable(journals.get(journalId));
  }

  @Override
  public synchronized List<LedgerJournal> findJournalsByMerchant(MerchantId merchantId) {
    return journals.values().stream()
        .filter(journal -> journal.merchantId().equals(merchantId))
        .sorted(Comparator.comparing(LedgerJournal::createdAt).reversed())
        .toList();
  }

  @Override
  public synchronized List<LedgerEntry> findEntries(UUID journalId) {
    return findJournal(journalId).map(LedgerJournal::entries).orElseGet(List::of);
  }

  @Override
  public synchronized AssetBalance balance(MerchantId merchantId, UUID assetId) {
    BigInteger available = BigInteger.ZERO;
    BigInteger frozen = BigInteger.ZERO;
    for (LedgerJournal journal : journals.values()) {
      for (LedgerEntry entry : journal.entries()) {
        if (!entry.assetId().equals(assetId) || !merchantId.equals(entry.merchantId())) {
          continue;
        }
        BigInteger delta =
            entry.direction() == LedgerDirection.CREDIT
                ? entry.amount().asBigInteger()
                : entry.amount().asBigInteger().negate();
        if (entry.accountType() == LedgerAccountType.MERCHANT_AVAILABLE) {
          available = available.add(delta);
        } else if (entry.accountType() == LedgerAccountType.MERCHANT_FROZEN) {
          frozen = frozen.add(delta);
        }
      }
    }
    if (available.signum() < 0 || frozen.signum() < 0) {
      throw new IllegalStateException("Ledger projection produced a negative merchant balance");
    }
    return new AssetBalance(
        merchantId, assetId, AtomicAmount.of(available), AtomicAmount.of(frozen));
  }

  @Override
  public synchronized BigInteger totalBalance(LedgerAccountType accountType) {
    return journals.values().stream()
        .flatMap(journal -> journal.entries().stream())
        .filter(entry -> entry.accountType() == accountType)
        .map(
            entry ->
                entry.direction() == LedgerDirection.CREDIT
                    ? entry.amount().asBigInteger()
                    : entry.amount().asBigInteger().negate())
        .reduce(BigInteger.ZERO, BigInteger::add);
  }
}
