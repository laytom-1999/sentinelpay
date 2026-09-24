package io.sentinelpay.funds;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Thread-safe exact-address registry; no address derivation is performed. */
public final class InMemoryDepositAddressRegistry implements DepositAddressRegistry {
  private final ConcurrentHashMap<String, DepositAddress> addresses = new ConcurrentHashMap<>();

  @Override
  public void register(DepositAddress address) {
    String key = key(address.chainId(), address.address());
    DepositAddress existing = addresses.putIfAbsent(key, address);
    if (existing != null && !existing.equals(address)) {
      throw new IllegalArgumentException("Deposit address already belongs to different metadata");
    }
  }

  @Override
  public Optional<DepositAddress> find(ChainId chainId, EvmAddress address) {
    return Optional.ofNullable(addresses.get(key(chainId, address))).filter(DepositAddress::active);
  }

  private static String key(ChainId chainId, EvmAddress address) {
    return chainId.value() + ":" + address.canonical();
  }
}
