package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** Preconfigured merchant wallet address; SentinelPay never derives or holds its key. */
public record DepositAddress(
    UUID id,
    MerchantId merchantId,
    String walletReference,
    ChainId chainId,
    EvmAddress address,
    boolean active) {
  public DepositAddress {
    Objects.requireNonNull(id, "Deposit address ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(walletReference, "Wallet reference must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(address, "Deposit address must not be null");
    if (!walletReference.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
      throw new IllegalArgumentException("Wallet reference must be 1 to 128 safe characters");
    }
  }

  public static DepositAddress active(
      MerchantId merchantId,
      String walletReference,
      ChainId chainId,
      EvmAddress address) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(address, "Deposit address must not be null");
    String key = "deposit-address:" + chainId.value() + ":" + address.canonical();
    return new DepositAddress(
        UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)),
        merchantId,
        walletReference,
        chainId,
        address,
        true);
  }
}
