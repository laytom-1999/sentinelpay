package io.sentinelpay.chain.signing;

import io.sentinelpay.domain.model.EvmAddress;
import java.util.Optional;

/** Default signer: it deliberately has neither an address nor credential material. */
public final class DisabledSigner implements SigningProvider {
  @Override
  public SignerType type() {
    return SignerType.DISABLED;
  }

  @Override
  public Optional<EvmAddress> address() {
    return Optional.empty();
  }

  @Override
  public String signPersonalMessage(byte[] payload) {
    throw new OutgoingTransactionsDisabledException();
  }
}
