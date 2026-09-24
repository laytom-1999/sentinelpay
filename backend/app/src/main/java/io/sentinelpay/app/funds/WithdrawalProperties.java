package io.sentinelpay.app.funds;

import java.math.BigInteger;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Bounded local/testnet withdrawal policy and polling settings. */
@ConfigurationProperties("sentinelpay.withdrawals")
public final class WithdrawalProperties {
  private BigInteger maximumAmountAtomic = new BigInteger("1000000000000000000000000");
  private Duration receiptTimeout = Duration.ofSeconds(30);

  public BigInteger getMaximumAmountAtomic() {
    return maximumAmountAtomic;
  }

  public void setMaximumAmountAtomic(BigInteger maximumAmountAtomic) {
    this.maximumAmountAtomic = maximumAmountAtomic;
  }

  public Duration getReceiptTimeout() {
    return receiptTimeout;
  }

  public void setReceiptTimeout(Duration receiptTimeout) {
    this.receiptTimeout = receiptTimeout;
  }
}
