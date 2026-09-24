package io.sentinelpay.funds;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Append-only, single-asset balanced journal. Corrections are new reversal journals. */
public record LedgerJournal(
    UUID id,
    MerchantId merchantId,
    UUID assetId,
    LedgerJournalType type,
    String businessKey,
    UUID originalJournalId,
    Instant createdAt,
    List<LedgerEntry> entries) {
  public LedgerJournal {
    Objects.requireNonNull(id, "Journal ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(assetId, "Asset ID must not be null");
    Objects.requireNonNull(type, "Journal type must not be null");
    Objects.requireNonNull(businessKey, "Business key must not be null");
    Objects.requireNonNull(createdAt, "Journal time must not be null");
    Objects.requireNonNull(entries, "Journal entries must not be null");
    if (businessKey.isBlank() || businessKey.length() > 255) {
      throw new IllegalArgumentException("Journal business key must be 1 to 255 characters");
    }
    entries = List.copyOf(entries);
    validate(type, id, merchantId, assetId, originalJournalId, entries);
  }

  public static LedgerJournal depositCredit(Deposit deposit, Instant at) {
    UUID id = UUID.randomUUID();
    return new LedgerJournal(
        id,
        deposit.merchantId(),
        deposit.assetId(),
        LedgerJournalType.DEPOSIT_CREDIT,
        deposit.businessKey() + ":credit",
        null,
        at,
        List.of(
            entry(
                id,
                deposit.assetId(),
                LedgerAccountType.ASSET_CLEARING,
                null,
                LedgerDirection.DEBIT,
                deposit.amount(),
                at),
            entry(
                id,
                deposit.assetId(),
                LedgerAccountType.MERCHANT_AVAILABLE,
                deposit.merchantId(),
                LedgerDirection.CREDIT,
                deposit.amount(),
                at)));
  }

  public static LedgerJournal depositReversal(
      Deposit deposit, LedgerJournal original, Instant at) {
    if (!original.id().equals(deposit.creditJournalId())
        || original.type() != LedgerJournalType.DEPOSIT_CREDIT
        || !original.assetId().equals(deposit.assetId())
        || !original.merchantId().equals(deposit.merchantId())) {
      throw new IllegalArgumentException("Original journal does not match the credited deposit");
    }
    UUID id = UUID.randomUUID();
    return new LedgerJournal(
        id,
        deposit.merchantId(),
        deposit.assetId(),
        LedgerJournalType.DEPOSIT_REVERSAL,
        deposit.businessKey() + ":reversal",
        original.id(),
        at,
        List.of(
            entry(
                id,
                deposit.assetId(),
                LedgerAccountType.MERCHANT_AVAILABLE,
                deposit.merchantId(),
                LedgerDirection.DEBIT,
                deposit.amount(),
                at),
            entry(
                id,
                deposit.assetId(),
                LedgerAccountType.ASSET_CLEARING,
                null,
                LedgerDirection.CREDIT,
                deposit.amount(),
                at)));
  }

  public static LedgerJournal withdrawalFreeze(Withdrawal withdrawal, Instant at) {
    UUID id = UUID.randomUUID();
    return new LedgerJournal(
        id,
        withdrawal.merchantId(),
        withdrawal.assetId(),
        LedgerJournalType.WITHDRAWAL_FREEZE,
        "withdrawal:" + withdrawal.id() + ":freeze",
        null,
        at,
        List.of(
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.MERCHANT_AVAILABLE,
                withdrawal.merchantId(),
                LedgerDirection.DEBIT,
                withdrawal.amount(),
                at),
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.MERCHANT_FROZEN,
                withdrawal.merchantId(),
                LedgerDirection.CREDIT,
                withdrawal.amount(),
                at)));
  }

  public static LedgerJournal withdrawalRelease(
      Withdrawal withdrawal, LedgerJournal freeze, Instant at) {
    requireWithdrawalJournal(withdrawal, freeze, LedgerJournalType.WITHDRAWAL_FREEZE);
    UUID id = UUID.randomUUID();
    return new LedgerJournal(
        id,
        withdrawal.merchantId(),
        withdrawal.assetId(),
        LedgerJournalType.WITHDRAWAL_RELEASE,
        "withdrawal:" + withdrawal.id() + ":release",
        freeze.id(),
        at,
        List.of(
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.MERCHANT_FROZEN,
                withdrawal.merchantId(),
                LedgerDirection.DEBIT,
                withdrawal.amount(),
                at),
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.MERCHANT_AVAILABLE,
                withdrawal.merchantId(),
                LedgerDirection.CREDIT,
                withdrawal.amount(),
                at)));
  }

  public static LedgerJournal withdrawalSettlement(Withdrawal withdrawal, Instant at) {
    UUID id = UUID.randomUUID();
    return new LedgerJournal(
        id,
        withdrawal.merchantId(),
        withdrawal.assetId(),
        LedgerJournalType.WITHDRAWAL_SETTLEMENT,
        "withdrawal:" + withdrawal.id() + ":settlement",
        null,
        at,
        List.of(
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.MERCHANT_FROZEN,
                withdrawal.merchantId(),
                LedgerDirection.DEBIT,
                withdrawal.amount(),
                at),
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.ASSET_CLEARING,
                null,
                LedgerDirection.CREDIT,
                withdrawal.amount(),
                at)));
  }

  public static LedgerJournal withdrawalReorgRestore(
      Withdrawal withdrawal, LedgerJournal settlement, Instant at) {
    requireWithdrawalJournal(withdrawal, settlement, LedgerJournalType.WITHDRAWAL_SETTLEMENT);
    UUID id = UUID.randomUUID();
    return new LedgerJournal(
        id,
        withdrawal.merchantId(),
        withdrawal.assetId(),
        LedgerJournalType.WITHDRAWAL_REORG_RESTORE,
        "withdrawal:" + withdrawal.id() + ":reorg-restore",
        settlement.id(),
        at,
        List.of(
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.ASSET_CLEARING,
                null,
                LedgerDirection.DEBIT,
                withdrawal.amount(),
                at),
            entry(
                id,
                withdrawal.assetId(),
                LedgerAccountType.MERCHANT_FROZEN,
                withdrawal.merchantId(),
                LedgerDirection.CREDIT,
                withdrawal.amount(),
                at)));
  }

  public BigInteger debitTotal() {
    return total(LedgerDirection.DEBIT);
  }

  public BigInteger creditTotal() {
    return total(LedgerDirection.CREDIT);
  }

  private BigInteger total(LedgerDirection direction) {
    return entries.stream()
        .filter(entry -> entry.direction() == direction)
        .map(entry -> entry.amount().asBigInteger())
        .reduce(BigInteger.ZERO, BigInteger::add);
  }

  private static LedgerEntry entry(
      UUID journalId,
      UUID assetId,
      LedgerAccountType accountType,
      MerchantId merchantId,
      LedgerDirection direction,
      AtomicAmount amount,
      Instant at) {
    return new LedgerEntry(
        UUID.randomUUID(), journalId, assetId, accountType, merchantId, direction, amount, at);
  }

  private static void validate(
      LedgerJournalType type,
      UUID journalId,
      MerchantId merchantId,
      UUID assetId,
      UUID originalJournalId,
      List<LedgerEntry> entries) {
    if (entries.size() < 2
        || entries.stream()
            .anyMatch(
                entry ->
                    !entry.journalId().equals(journalId)
                        || !entry.assetId().equals(assetId)
                        || (entry.merchantId() != null
                            && !entry.merchantId().equals(merchantId)))) {
      throw new IllegalArgumentException("Journal entries must share the journal and asset");
    }
    BigInteger debits =
        entries.stream()
            .filter(entry -> entry.direction() == LedgerDirection.DEBIT)
            .map(entry -> entry.amount().asBigInteger())
            .reduce(BigInteger.ZERO, BigInteger::add);
    BigInteger credits =
        entries.stream()
            .filter(entry -> entry.direction() == LedgerDirection.CREDIT)
            .map(entry -> entry.amount().asBigInteger())
            .reduce(BigInteger.ZERO, BigInteger::add);
    if (debits.signum() <= 0 || !debits.equals(credits)) {
      throw new IllegalArgumentException("Journal debits and credits must balance");
    }
    if (type.requiresOriginalJournal() != (originalJournalId != null)) {
      throw new IllegalArgumentException(
          "Journal original reference does not match its correction semantics");
    }
  }

  private static void requireWithdrawalJournal(
      Withdrawal withdrawal, LedgerJournal original, LedgerJournalType expectedType) {
    Objects.requireNonNull(withdrawal, "Withdrawal must not be null");
    Objects.requireNonNull(original, "Original journal must not be null");
    if (original.type() != expectedType
        || !original.assetId().equals(withdrawal.assetId())
        || !original.merchantId().equals(withdrawal.merchantId())) {
      throw new IllegalArgumentException("Original journal does not match the withdrawal");
    }
  }
}
