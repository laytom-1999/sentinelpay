package io.sentinelpay.app.chain;

import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.signing.DisabledSigner;
import io.sentinelpay.chain.signing.LocalDevSigner;
import io.sentinelpay.chain.signing.SigningProvider;
import io.sentinelpay.chain.signing.TestnetSigner;
import java.util.Arrays;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Wires the no-signer default and opt-in test-account signing profiles. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ChainProperties.class, TestnetProperties.class})
class ChainSigningConfiguration {
  private static final String SIGNER_PRIVATE_KEY_ENV = "SENTINEL_SIGNER_PRIVATE_KEY";

  @Bean
  ChainProfile chainProfile(Environment environment) {
    boolean local = hasActiveProfile(environment, "local");
    boolean testnet = hasActiveProfile(environment, "testnet");
    if (local && testnet) {
      throw new IllegalArgumentException("Only one of the local or testnet chain profiles may be active");
    }
    if (local) {
      return ChainProfile.LOCAL;
    }
    if (testnet) {
      return ChainProfile.TESTNET;
    }
    return ChainProfile.DEFAULT;
  }

  @Bean
  SigningProvider signingProvider(
      ChainProfile chainProfile, ChainProperties chainProperties, TestnetProperties testnetProperties) {
    chainProperties.validateFor(chainProfile);
    testnetProperties.validateFor(chainProfile);
    if (chainProfile == ChainProfile.DEFAULT || !chainProperties.isOutgoingTransactionsEnabled()) {
      return new DisabledSigner();
    }

    String privateKey = System.getenv(SIGNER_PRIVATE_KEY_ENV);
    return switch (chainProfile) {
      case LOCAL -> new LocalDevSigner(privateKey);
      case TESTNET -> new TestnetSigner(privateKey);
      case DEFAULT -> throw new IllegalStateException("Default profile must use DisabledSigner");
    };
  }

  private static boolean hasActiveProfile(Environment environment, String profile) {
    return Arrays.asList(environment.getActiveProfiles()).contains(profile);
  }
}
