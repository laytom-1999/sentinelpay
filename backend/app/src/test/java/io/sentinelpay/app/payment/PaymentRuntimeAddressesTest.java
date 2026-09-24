package io.sentinelpay.app.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.sentinelpay.app.chain.ChainProperties;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.signing.SigningProvider;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PaymentRuntimeAddressesTest {
  @Test
  void resolvesTheDeployedRouterAndActualSignerForALiveLocalProfile() {
    ChainProperties properties = new ChainProperties();
    properties.setRpcUrl("http://127.0.0.1:8545");
    properties.setChainId(31_337L);
    properties.setFinalityConfirmations(1);
    properties.setPaymentRouterAddress("0x1111111111111111111111111111111111111111");
    properties.setMockUsdcAddress("0x2222222222222222222222222222222222222222");
    properties.setOutgoingTransactionsEnabled(true);
    SigningProvider signer = mock(SigningProvider.class);
    when(signer.address())
        .thenReturn(Optional.of(EvmAddress.parse("0x3333333333333333333333333333333333333333")));

    PaymentRuntimeAddresses addresses =
        PaymentRuntimeAddresses.resolve(ChainProfile.LOCAL, properties, signer);

    assertThat(addresses.routerAddress().canonical())
        .isEqualTo("0x1111111111111111111111111111111111111111");
    assertThat(addresses.signerAddress().canonical())
        .isEqualTo("0x3333333333333333333333333333333333333333");
  }
}
