package io.sentinelpay.chain.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.net.URI;
import org.junit.jupiter.api.Test;

class ChainConfigurationTest {

  @Test
  void acceptsAnExplicitlyEnabledLocalConfiguration() {
    assertDoesNotThrow(
        () ->
            new ChainConfiguration(
                ChainProfile.LOCAL,
                URI.create("http://127.0.0.1:8545"),
                new ChainId(31_337),
                2,
                EvmAddress.parse("0x1111111111111111111111111111111111111111"),
                EvmAddress.parse("0x2222222222222222222222222222222222222222"),
                true));
  }

  @Test
  void rejectsOutgoingTransactionsInTheDefaultProfile() {
    IllegalArgumentException exception =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                new ChainConfiguration(
                    ChainProfile.DEFAULT,
                    URI.create("http://127.0.0.1:8545"),
                    new ChainId(31_337),
                    2,
                    EvmAddress.parse("0x1111111111111111111111111111111111111111"),
                    EvmAddress.parse("0x2222222222222222222222222222222222222222"),
                    true));

    assertTrue(exception.getMessage().contains("default"));
  }

  @Test
  void rejectsInvalidFinalityConfirmationCount() {
    IllegalArgumentException exception =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                new ChainConfiguration(
                    ChainProfile.LOCAL,
                    URI.create("http://127.0.0.1:8545"),
                    new ChainId(31_337),
                    0,
                    EvmAddress.parse("0x1111111111111111111111111111111111111111"),
                    EvmAddress.parse("0x2222222222222222222222222222222222222222"),
                    false));

    assertTrue(exception.getMessage().contains("Finality"));
  }
}
