package io.sentinelpay.app.funds;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Non-secret, fixed registry entries for the local/testnet reference implementation. */
@ConfigurationProperties("sentinelpay.funds")
public final class FundsProperties {
  private List<AssetDefinition> assets = new ArrayList<>();
  private List<DepositAddressDefinition> depositAddresses = new ArrayList<>();

  public List<AssetDefinition> getAssets() {
    return assets;
  }

  public void setAssets(List<AssetDefinition> assets) {
    this.assets = assets == null ? new ArrayList<>() : new ArrayList<>(assets);
  }

  public List<DepositAddressDefinition> getDepositAddresses() {
    return depositAddresses;
  }

  public void setDepositAddresses(List<DepositAddressDefinition> depositAddresses) {
    this.depositAddresses =
        depositAddresses == null ? new ArrayList<>() : new ArrayList<>(depositAddresses);
  }

  public static final class AssetDefinition {
    private Long chainId;
    private String tokenAddress;
    private Integer decimals;
    private String symbol;

    public Long getChainId() {
      return chainId;
    }

    public void setChainId(Long chainId) {
      this.chainId = chainId;
    }

    public String getTokenAddress() {
      return tokenAddress;
    }

    public void setTokenAddress(String tokenAddress) {
      this.tokenAddress = tokenAddress;
    }

    public Integer getDecimals() {
      return decimals;
    }

    public void setDecimals(Integer decimals) {
      this.decimals = decimals;
    }

    public String getSymbol() {
      return symbol;
    }

    public void setSymbol(String symbol) {
      this.symbol = symbol;
    }
  }

  public static final class DepositAddressDefinition {
    private String merchantId;
    private String walletReference;
    private Long chainId;
    private String address;

    public String getMerchantId() {
      return merchantId;
    }

    public void setMerchantId(String merchantId) {
      this.merchantId = merchantId;
    }

    public String getWalletReference() {
      return walletReference;
    }

    public void setWalletReference(String walletReference) {
      this.walletReference = walletReference;
    }

    public Long getChainId() {
      return chainId;
    }

    public void setChainId(Long chainId) {
      this.chainId = chainId;
    }

    public String getAddress() {
      return address;
    }

    public void setAddress(String address) {
      this.address = address;
    }
  }
}
