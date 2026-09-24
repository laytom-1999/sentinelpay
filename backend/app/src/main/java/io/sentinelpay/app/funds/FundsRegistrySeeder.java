package io.sentinelpay.app.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.DepositAddress;
import io.sentinelpay.funds.DepositAddressRegistry;

final class FundsRegistrySeeder {
  private FundsRegistrySeeder() {}

  static void seedAssets(FundsProperties properties, AssetRegistry assets) {
    for (FundsProperties.AssetDefinition definition : properties.getAssets()) {
      require(definition.getChainId(), "funds asset chain-id");
      require(definition.getDecimals(), "funds asset decimals");
      assets.register(
          Asset.enabled(
              new ChainId(definition.getChainId()),
              EvmAddress.parse(require(definition.getTokenAddress(), "funds asset token-address")),
              definition.getDecimals(),
              require(definition.getSymbol(), "funds asset symbol")));
    }
  }

  static void seedAddresses(
      FundsProperties properties, DepositAddressRegistry depositAddresses) {
    for (FundsProperties.DepositAddressDefinition definition : properties.getDepositAddresses()) {
      require(definition.getChainId(), "deposit address chain-id");
      depositAddresses.register(
          DepositAddress.active(
              new MerchantId(require(definition.getMerchantId(), "deposit address merchant-id")),
              require(definition.getWalletReference(), "deposit address wallet-reference"),
              new ChainId(definition.getChainId()),
              EvmAddress.parse(require(definition.getAddress(), "deposit address"))));
    }
  }

  private static String require(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " must be configured");
    }
    return value;
  }

  private static <T> T require(T value, String field) {
    if (value == null) {
      throw new IllegalArgumentException(field + " must be configured");
    }
    return value;
  }
}
