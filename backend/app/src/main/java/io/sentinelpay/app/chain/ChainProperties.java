package io.sentinelpay.app.chain;

import io.sentinelpay.chain.config.ChainConfiguration;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Binds the non-secret {@code SENTINEL_CHAIN_*} configuration keys. */
@ConfigurationProperties("sentinel.chain")
public final class ChainProperties {
  private String rpcUrl;
  private String secondaryRpcUrl;
  private Long chainId;
  private Integer finalityConfirmations;
  private String paymentRouterAddress;
  private String mockUsdcAddress;
  private boolean outgoingTransactionsEnabled;

  public void validateFor(ChainProfile profile) {
    if (profile == ChainProfile.DEFAULT) {
      if (outgoingTransactionsEnabled) {
        throw new IllegalArgumentException(
            "The default profile cannot enable outgoing transactions");
      }
      return;
    }
    requireConfiguration(profile);
  }

  public ChainConfiguration requireConfiguration(ChainProfile profile) {
    if (profile == ChainProfile.DEFAULT) {
      validateFor(profile);
      throw new IllegalArgumentException("The default profile has no chain configuration");
    }
    try {
      return new ChainConfiguration(
          profile,
          URI.create(required(rpcUrl, "SENTINEL_CHAIN_RPC_URL")),
          optionalUri(secondaryRpcUrl),
          new ChainId(required(chainId, "SENTINEL_CHAIN_ID")),
          required(finalityConfirmations, "SENTINEL_CHAIN_FINALITY_CONFIRMATIONS"),
          EvmAddress.parse(required(paymentRouterAddress, "SENTINEL_CHAIN_PAYMENT_ROUTER_ADDRESS")),
          EvmAddress.parse(required(mockUsdcAddress, "SENTINEL_CHAIN_MOCK_USDC_ADDRESS")),
          outgoingTransactionsEnabled);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("Invalid chain configuration: " + exception.getMessage(), exception);
    }
  }

  public String getRpcUrl() {
    return rpcUrl;
  }

  public void setRpcUrl(String rpcUrl) {
    this.rpcUrl = rpcUrl;
  }

  public String getSecondaryRpcUrl() {
    return secondaryRpcUrl;
  }

  public void setSecondaryRpcUrl(String secondaryRpcUrl) {
    this.secondaryRpcUrl = secondaryRpcUrl;
  }

  public Long getChainId() {
    return chainId;
  }

  public void setChainId(Long chainId) {
    this.chainId = chainId;
  }

  public Integer getFinalityConfirmations() {
    return finalityConfirmations;
  }

  public void setFinalityConfirmations(Integer finalityConfirmations) {
    this.finalityConfirmations = finalityConfirmations;
  }

  public String getPaymentRouterAddress() {
    return paymentRouterAddress;
  }

  public void setPaymentRouterAddress(String paymentRouterAddress) {
    this.paymentRouterAddress = paymentRouterAddress;
  }

  public String getMockUsdcAddress() {
    return mockUsdcAddress;
  }

  public void setMockUsdcAddress(String mockUsdcAddress) {
    this.mockUsdcAddress = mockUsdcAddress;
  }

  public boolean isOutgoingTransactionsEnabled() {
    return outgoingTransactionsEnabled;
  }

  public void setOutgoingTransactionsEnabled(boolean outgoingTransactionsEnabled) {
    this.outgoingTransactionsEnabled = outgoingTransactionsEnabled;
  }

  private static String required(String value, String key) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(key + " must be set");
    }
    return value;
  }

  private static long required(Long value, String key) {
    if (value == null) {
      throw new IllegalArgumentException(key + " must be set");
    }
    return value;
  }

  private static int required(Integer value, String key) {
    if (value == null) {
      throw new IllegalArgumentException(key + " must be set");
    }
    return value;
  }

  private static URI optionalUri(String value) {
    return value == null || value.isBlank() ? null : URI.create(value);
  }
}
