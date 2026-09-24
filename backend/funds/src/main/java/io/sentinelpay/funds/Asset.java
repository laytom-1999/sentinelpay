package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** One explicitly allow-listed ERC20 asset; metadata is configuration, not RPC discovery. */
public record Asset(
    UUID id,
    ChainId chainId,
    EvmAddress tokenAddress,
    int decimals,
    String symbol,
    boolean enabled) {
  public Asset {
    Objects.requireNonNull(id, "Asset ID must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(tokenAddress, "Token address must not be null");
    Objects.requireNonNull(symbol, "Asset symbol must not be null");
    if (decimals < 0 || decimals > 255) {
      throw new IllegalArgumentException("Asset decimals must be between 0 and 255");
    }
    if (!symbol.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,31}")) {
      throw new IllegalArgumentException("Asset symbol must be 1 to 32 safe characters");
    }
  }

  public static Asset enabled(
      ChainId chainId, EvmAddress tokenAddress, int decimals, String symbol) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(tokenAddress, "Token address must not be null");
    String key = "asset:" + chainId.value() + ":" + tokenAddress.canonical();
    return new Asset(
        UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)),
        chainId,
        tokenAddress,
        decimals,
        symbol,
        true);
  }
}
