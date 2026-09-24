package io.sentinelpay.funds;

public enum LedgerJournalType {
  DEPOSIT_CREDIT,
  DEPOSIT_REVERSAL,
  WITHDRAWAL_FREEZE,
  WITHDRAWAL_RELEASE,
  WITHDRAWAL_SETTLEMENT,
  WITHDRAWAL_REORG_RESTORE;

  public boolean requiresOriginalJournal() {
    return this == DEPOSIT_REVERSAL
        || this == WITHDRAWAL_RELEASE
        || this == WITHDRAWAL_REORG_RESTORE;
  }
}
