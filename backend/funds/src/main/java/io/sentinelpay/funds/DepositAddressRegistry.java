package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.Optional;

/** Maps a configured on-chain recipient to exactly one merchant wallet scope. */
public interface DepositAddressRegistry {
  void register(DepositAddress address);

  Optional<DepositAddress> find(ChainId chainId, EvmAddress address);
}
