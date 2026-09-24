package io.sentinelpay.funds;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.payment.MerchantId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable debit or credit line. Balances are projections over these lines. */
public record LedgerEntry(
    UUID id,
    UUID journalId,
    UUID assetId,
    LedgerAccountType accountType,
    MerchantId merchantId,
    LedgerDirection direction,
    AtomicAmount amount,
    Instant createdAt) {
  public LedgerEntry {
    Objects.requireNonNull(id, "Entry ID must not be null");
    Objects.requireNonNull(journalId, "Journal ID must not be null");
    Objects.requireNonNull(assetId, "Asset ID must not be null");
    Objects.requireNonNull(accountType, "Account type must not be null");
    Objects.requireNonNull(direction, "Direction must not be null");
    Objects.requireNonNull(amount, "Entry amount must not be null");
    Objects.requireNonNull(createdAt, "Entry time must not be null");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("Ledger entry amount must be positive");
    }
    if (accountType.merchantScoped() != (merchantId != null)) {
      throw new IllegalArgumentException("Merchant account scope does not match account semantics");
    }
  }
}
