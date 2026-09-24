package io.sentinelpay.app.payment;

import io.sentinelpay.app.chain.ChainProperties;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.DisabledChainGateway;
import io.sentinelpay.chain.gateway.Web3jChainGateway;
import java.time.Clock;
import java.time.Duration;

/**
 * Chooses the chain gateway for the active profile. Only an explicit local/testnet profile with
 * outgoing transactions enabled and an environment-provided signer key produces a live gateway;
 * every other combination stays safely disabled.
 */
final class ChainGatewaySupport {
  private static final String SIGNER_PRIVATE_KEY_ENV = "SENTINEL_SIGNER_PRIVATE_KEY";

  private ChainGatewaySupport() {}

  static ChainGateway select(ChainProfile chainProfile, ChainProperties chainProperties) {
    if (chainProfile == ChainProfile.DEFAULT || !chainProperties.isOutgoingTransactionsEnabled()) {
      return new DisabledChainGateway();
    }
    String privateKey = System.getenv(SIGNER_PRIVATE_KEY_ENV);
    if (privateKey == null || privateKey.isBlank()) {
      return new DisabledChainGateway();
    }
    return new Web3jChainGateway(
        chainProperties.requireConfiguration(chainProfile),
        privateKey,
        Duration.ofSeconds(5),
        Duration.ofSeconds(10),
        Duration.ofSeconds(30),
        Clock.systemUTC());
  }
}
