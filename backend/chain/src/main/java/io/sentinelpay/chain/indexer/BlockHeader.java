package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.Objects;

/** Header evidence used to retain the canonical chain and detect parent-hash discontinuities. */
public record BlockHeader(ChainId chainId, BigInteger number, String hash, String parentHash) {
  public BlockHeader {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(number, "Block number must not be null");
    if (number.signum() < 0) {
      throw new IllegalArgumentException("Block number must not be negative");
    }
    hash = HexValues.hash(hash, "Block hash");
    parentHash = HexValues.hash(parentHash, "Parent hash");
  }
}
