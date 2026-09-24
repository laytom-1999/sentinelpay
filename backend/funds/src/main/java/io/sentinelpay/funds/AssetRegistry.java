package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Fixed ERC20 allow-list. Re-registering a key with different metadata must fail. */
public interface AssetRegistry {
  void register(Asset asset);

  Optional<Asset> find(ChainId chainId, EvmAddress tokenAddress);

  Optional<Asset> findById(UUID assetId);

  List<Asset> findEnabledByChain(ChainId chainId);
}
