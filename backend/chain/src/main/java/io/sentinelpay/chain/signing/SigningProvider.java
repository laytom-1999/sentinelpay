package io.sentinelpay.chain.signing;

import io.sentinelpay.domain.model.EvmAddress;
import java.util.Optional;

/**
 * Boundary around short-lived test-account key material. This port performs offline EIP-191
 * signatures only; network submission stays in the plan 04 ChainGateway.
 */
public interface SigningProvider {
  SignerType type();

  Optional<EvmAddress> address();

  String signPersonalMessage(byte[] payload);
}
