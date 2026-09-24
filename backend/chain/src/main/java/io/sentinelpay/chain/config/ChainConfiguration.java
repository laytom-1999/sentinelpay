package io.sentinelpay.chain.config;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.net.URI;
import java.util.Objects;

/**
 * Fully validated configuration for an explicitly selected test network. It contains no signer
 * material and is safe to expose to diagnostics after URI credentials have been redacted.
 */
public record ChainConfiguration(
    ChainProfile profile,
    URI rpcUrl,
    URI secondaryRpcUrl,
    ChainId chainId,
    int finalityConfirmations,
    EvmAddress paymentRouterAddress,
    EvmAddress mockUsdcAddress,
    boolean outgoingTransactionsEnabled) {

  public ChainConfiguration {
    Objects.requireNonNull(profile, "Chain profile must not be null");
    Objects.requireNonNull(rpcUrl, "Chain RPC URL must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(paymentRouterAddress, "Payment router address must not be null");
    Objects.requireNonNull(mockUsdcAddress, "MockUSDC address must not be null");
    if (!rpcUrl.isAbsolute() || rpcUrl.getHost() == null) {
      throw new IllegalArgumentException("Chain RPC URL must be an absolute HTTP(S) URL");
    }
    if (!"http".equalsIgnoreCase(rpcUrl.getScheme()) && !"https".equalsIgnoreCase(rpcUrl.getScheme())) {
      throw new IllegalArgumentException("Chain RPC URL must use HTTP or HTTPS");
    }
    if (secondaryRpcUrl != null
        && (!secondaryRpcUrl.isAbsolute()
            || secondaryRpcUrl.getHost() == null
            || (!"http".equalsIgnoreCase(secondaryRpcUrl.getScheme())
                && !"https".equalsIgnoreCase(secondaryRpcUrl.getScheme())))) {
      throw new IllegalArgumentException("Secondary chain RPC URL must be an absolute HTTP(S) URL");
    }
    if (finalityConfirmations <= 0) {
      throw new IllegalArgumentException("Finality confirmations must be positive");
    }
    if (profile == ChainProfile.DEFAULT && outgoingTransactionsEnabled) {
      throw new IllegalArgumentException("The default profile cannot enable outgoing transactions");
    }
  }

  public ChainConfiguration(
      ChainProfile profile,
      URI rpcUrl,
      ChainId chainId,
      int finalityConfirmations,
      EvmAddress paymentRouterAddress,
      EvmAddress mockUsdcAddress,
      boolean outgoingTransactionsEnabled) {
    this(
        profile,
        rpcUrl,
        null,
        chainId,
        finalityConfirmations,
        paymentRouterAddress,
        mockUsdcAddress,
        outgoingTransactionsEnabled);
  }
}
