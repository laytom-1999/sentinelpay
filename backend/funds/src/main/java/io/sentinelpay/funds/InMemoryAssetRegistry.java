package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Thread-safe configuration registry used by local/reference tests. */
public final class InMemoryAssetRegistry implements AssetRegistry {
  private final ConcurrentHashMap<String, Asset> byChainAndToken = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<UUID, Asset> byId = new ConcurrentHashMap<>();

  @Override
  public void register(Asset asset) {
    String key = key(asset.chainId(), asset.tokenAddress());
    Asset existing = byChainAndToken.putIfAbsent(key, asset);
    if (existing != null && !existing.equals(asset)) {
      throw new IllegalArgumentException("Asset metadata conflicts with the registered allow-list");
    }
    Asset idOwner = byId.putIfAbsent(asset.id(), asset);
    if (idOwner != null && !idOwner.equals(asset)) {
      throw new IllegalArgumentException("Asset ID conflicts with the registered allow-list");
    }
  }

  @Override
  public Optional<Asset> find(ChainId chainId, EvmAddress tokenAddress) {
    return Optional.ofNullable(byChainAndToken.get(key(chainId, tokenAddress)));
  }

  @Override
  public Optional<Asset> findById(UUID assetId) {
    return Optional.ofNullable(byId.get(assetId));
  }

  @Override
  public List<Asset> findEnabledByChain(ChainId chainId) {
    return byId.values().stream()
        .filter(Asset::enabled)
        .filter(asset -> asset.chainId().equals(chainId))
        .sorted(java.util.Comparator.comparing(asset -> asset.tokenAddress().canonical()))
        .toList();
  }

  private static String key(ChainId chainId, EvmAddress address) {
    return chainId.value() + ":" + address.canonical();
  }
}
