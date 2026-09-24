package io.sentinelpay.app.payment;

import io.sentinelpay.app.chain.ChainProperties;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.signing.SigningProvider;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.Objects;

/** Addresses used to build payment calldata; live profiles resolve them from validated runtime configuration. */
record PaymentRuntimeAddresses(EvmAddress routerAddress, EvmAddress signerAddress) {
  private static final EvmAddress DISABLED_ADDRESS =
      EvmAddress.parse("0x0000000000000000000000000000000000000000");

  PaymentRuntimeAddresses {
    Objects.requireNonNull(routerAddress, "Router address must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
  }

  static PaymentRuntimeAddresses resolve(
      ChainProfile profile, ChainProperties properties, SigningProvider signer) {
    Objects.requireNonNull(profile, "Chain profile must not be null");
    Objects.requireNonNull(properties, "Chain properties must not be null");
    Objects.requireNonNull(signer, "Signing provider must not be null");
    if (profile == ChainProfile.DEFAULT) {
      return new PaymentRuntimeAddresses(DISABLED_ADDRESS, DISABLED_ADDRESS);
    }
    return new PaymentRuntimeAddresses(
        properties.requireConfiguration(profile).paymentRouterAddress(),
        signer.address().orElse(DISABLED_ADDRESS));
  }
}
