package io.sentinelpay.funds;

import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.payment.MerchantId;
import java.util.Objects;
import java.util.UUID;

/** Merchant balance projection derived exclusively from immutable ledger entries. */
public record AssetBalance(
    MerchantId merchantId, UUID assetId, AtomicAmount available, AtomicAmount frozen) {
  public AssetBalance {
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(assetId, "Asset ID must not be null");
    Objects.requireNonNull(available, "Available balance must not be null");
    Objects.requireNonNull(frozen, "Frozen balance must not be null");
  }
}
