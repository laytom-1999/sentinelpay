package io.sentinelpay.app.chain;

import io.sentinelpay.chain.config.ChainProfile;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Binds the optional public faucet endpoint without ever calling it from application code. */
@ConfigurationProperties("sentinel.testnet")
public final class TestnetProperties {
  private String faucetUrl;

  public void validateFor(ChainProfile profile) {
    if (profile != ChainProfile.TESTNET || faucetUrl == null || faucetUrl.isBlank()) {
      return;
    }
    try {
      URI faucet = URI.create(faucetUrl);
      if (!faucet.isAbsolute()
          || faucet.getHost() == null
          || (!"http".equalsIgnoreCase(faucet.getScheme())
              && !"https".equalsIgnoreCase(faucet.getScheme()))) {
        throw new IllegalArgumentException("SENTINEL_TESTNET_FAUCET_URL must be an absolute HTTP(S) URL");
      }
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("Invalid testnet configuration: " + exception.getMessage(), exception);
    }
  }

  public String getFaucetUrl() {
    return faucetUrl;
  }

  public void setFaucetUrl(String faucetUrl) {
    this.faucetUrl = faucetUrl;
  }
}
