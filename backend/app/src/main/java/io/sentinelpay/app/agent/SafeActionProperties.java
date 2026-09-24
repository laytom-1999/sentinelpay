package io.sentinelpay.app.agent;

import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Non-secret safe-action policy. Execution remains disabled unless explicitly opted in. */
@ConfigurationProperties("sentinelpay.safe-action")
public final class SafeActionProperties {
  private boolean enabled;
  private boolean killSwitch;
  private String policyVersion = "safe-erc20-v1";
  private List<Long> allowedChainIds = new ArrayList<>(List.of(31_337L));
  private List<String> allowedSignerAddresses = new ArrayList<>(List.of(zeroAddress()));
  private List<String> allowedTokenAddresses = new ArrayList<>(List.of(zeroAddress()));
  private List<String> allowedRecipientAddresses = new ArrayList<>(List.of(zeroAddress()));
  private BigInteger maximumSingleAmountAtomic = BigInteger.ONE;
  private BigInteger maximumCumulativeAmountAtomic = BigInteger.ONE;
  private BigInteger maximumGasLimit = BigInteger.valueOf(1_000_000);
  private BigInteger maximumPriorityFeePerGas = BigInteger.TEN.pow(18);
  private BigInteger maximumFeePerGas = BigInteger.TEN.pow(19);
  private Duration approvalTtl = Duration.ofMinutes(5);
  private Duration executionLease = Duration.ofSeconds(30);

  public boolean isEnabled() { return enabled; }
  public void setEnabled(boolean enabled) { this.enabled = enabled; }
  public boolean isKillSwitch() { return killSwitch; }
  public void setKillSwitch(boolean killSwitch) { this.killSwitch = killSwitch; }
  public String getPolicyVersion() { return policyVersion; }
  public void setPolicyVersion(String policyVersion) { this.policyVersion = policyVersion; }
  public List<Long> getAllowedChainIds() { return allowedChainIds; }
  public void setAllowedChainIds(List<Long> value) { this.allowedChainIds = copy(value); }
  public List<String> getAllowedSignerAddresses() { return allowedSignerAddresses; }
  public void setAllowedSignerAddresses(List<String> value) { this.allowedSignerAddresses = copy(value); }
  public List<String> getAllowedTokenAddresses() { return allowedTokenAddresses; }
  public void setAllowedTokenAddresses(List<String> value) { this.allowedTokenAddresses = copy(value); }
  public List<String> getAllowedRecipientAddresses() { return allowedRecipientAddresses; }
  public void setAllowedRecipientAddresses(List<String> value) { this.allowedRecipientAddresses = copy(value); }
  public BigInteger getMaximumSingleAmountAtomic() { return maximumSingleAmountAtomic; }
  public void setMaximumSingleAmountAtomic(BigInteger value) { this.maximumSingleAmountAtomic = value; }
  public BigInteger getMaximumCumulativeAmountAtomic() { return maximumCumulativeAmountAtomic; }
  public void setMaximumCumulativeAmountAtomic(BigInteger value) { this.maximumCumulativeAmountAtomic = value; }
  public BigInteger getMaximumGasLimit() { return maximumGasLimit; }
  public void setMaximumGasLimit(BigInteger value) { this.maximumGasLimit = value; }
  public BigInteger getMaximumPriorityFeePerGas() { return maximumPriorityFeePerGas; }
  public void setMaximumPriorityFeePerGas(BigInteger value) { this.maximumPriorityFeePerGas = value; }
  public BigInteger getMaximumFeePerGas() { return maximumFeePerGas; }
  public void setMaximumFeePerGas(BigInteger value) { this.maximumFeePerGas = value; }
  public Duration getApprovalTtl() { return approvalTtl; }
  public void setApprovalTtl(Duration value) { this.approvalTtl = value; }
  public Duration getExecutionLease() { return executionLease; }
  public void setExecutionLease(Duration value) { this.executionLease = value; }

  private static <T> List<T> copy(List<T> value) {
    return value == null ? new ArrayList<>() : new ArrayList<>(value);
  }

  private static String zeroAddress() {
    return "0x0000000000000000000000000000000000000000";
  }
}
