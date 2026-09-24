package io.sentinelpay.chain.nonce;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.Objects;

/** A pending nonce is unique only for one chain and one signer address. */
public record NonceScope(ChainId chainId, EvmAddress signerAddress) {
  public NonceScope {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
  }
}
