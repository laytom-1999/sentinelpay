package io.sentinelpay.app.chain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.sentinelpay.chain.config.ChainConfiguration;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.signing.SignerType;
import io.sentinelpay.chain.signing.SigningProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ChainPropertiesTest {
  @Test
  void buildsValidatedLocalAnvilConfiguration() {
    ChainProperties properties = localProperties();

    ChainConfiguration configuration = properties.requireConfiguration(ChainProfile.LOCAL);

    assertThat(configuration.chainId().value()).isEqualTo(31_337L);
    assertThat(configuration.rpcUrl().toString()).isEqualTo("http://127.0.0.1:8545");
    assertThat(configuration.outgoingTransactionsEnabled()).isFalse();
  }

  @Test
  void defaultProfileRejectsOutgoingTransactionsEvenWhenNoSignerExists() {
    new ApplicationContextRunner()
        .withUserConfiguration(ChainSigningConfiguration.class)
        .withPropertyValues("sentinel.chain.outgoing-transactions-enabled=true")
        .run(
            context -> {
              assertThat(context.getStartupFailure()).isNotNull();
              assertThat(context.getStartupFailure())
                  .hasMessageContaining("default profile cannot enable outgoing transactions");
            });
  }

  @Test
  void localConfigurationRejectsMissingOrMalformedValues() {
    ChainProperties properties = localProperties();
    properties.setFinalityConfirmations(0);

    assertThatThrownBy(() -> properties.requireConfiguration(ChainProfile.LOCAL))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Finality");
  }

  @Test
  void localProfileBindsAnvilSettingsWithoutLoadingAKeyUntilOutgoingIsEnabled() {
    new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().setActiveProfiles("local"))
        .withUserConfiguration(ChainSigningConfiguration.class)
        .withPropertyValues(
            "sentinel.chain.rpc-url=http://127.0.0.1:8545",
            "sentinel.chain.chain-id=31337",
            "sentinel.chain.finality-confirmations=2",
            "sentinel.chain.payment-router-address=0x1111111111111111111111111111111111111111",
            "sentinel.chain.mock-usdc-address=0x2222222222222222222222222222222222222222",
            "sentinel.chain.outgoing-transactions-enabled=false")
        .run(
            context -> {
              assertThat(context.getStartupFailure()).isNull();
              assertThat(context.getBean(SigningProvider.class).type()).isEqualTo(SignerType.DISABLED);
            });
  }

  @Test
  void rejectsActivatingLocalAndTestnetTogether() {
    new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().setActiveProfiles("local", "testnet"))
        .withUserConfiguration(ChainSigningConfiguration.class)
        .run(
            context -> {
              assertThat(context.getStartupFailure()).isNotNull();
              assertThat(context.getStartupFailure())
                  .hasMessageContaining("Only one of the local or testnet chain profiles");
            });
  }

  @Test
  void testnetFaucetUrlMustUseHttpOrHttps() {
    TestnetProperties properties = new TestnetProperties();
    properties.setFaucetUrl("file:///not-a-faucet");

    assertThatThrownBy(() -> properties.validateFor(ChainProfile.TESTNET))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("SENTINEL_TESTNET_FAUCET_URL");
  }

  private static ChainProperties localProperties() {
    ChainProperties properties = new ChainProperties();
    properties.setRpcUrl("http://127.0.0.1:8545");
    properties.setChainId(31_337L);
    properties.setFinalityConfirmations(2);
    properties.setPaymentRouterAddress("0x1111111111111111111111111111111111111111");
    properties.setMockUsdcAddress("0x2222222222222222222222222222222222222222");
    properties.setOutgoingTransactionsEnabled(false);
    return properties;
  }
}
