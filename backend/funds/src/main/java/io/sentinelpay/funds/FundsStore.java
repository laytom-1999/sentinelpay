package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Persistence boundary for deposits and append-only ledger evidence. */
public interface FundsStore {
  boolean recordDepositIfAbsent(Deposit deposit);

  Optional<Deposit> findDeposit(UUID depositId);

  /** Persistent adapters lock the row until the surrounding transaction completes. */
  Optional<Deposit> findDepositForUpdate(UUID depositId);

  List<Deposit> findDepositsByMerchant(MerchantId merchantId);

  List<Deposit> findPendingDeposits(ChainId chainId, BigInteger maximumBlockNumber);

  List<Deposit> findDepositsByBlockHashes(ChainId chainId, Set<String> blockHashes);

  void saveDeposit(Deposit deposit);

  void appendJournal(LedgerJournal journal);

  Optional<LedgerJournal> findJournal(UUID journalId);

  List<LedgerJournal> findJournalsByMerchant(MerchantId merchantId);

  List<LedgerEntry> findEntries(UUID journalId);

  AssetBalance balance(MerchantId merchantId, UUID assetId);

  /** Cross-tenant aggregate reserved for metrics; no merchant label is emitted. */
  BigInteger totalBalance(LedgerAccountType accountType);
}
