package io.sentinelpay.funds;

import java.time.Duration;

@FunctionalInterface
public interface WithdrawalSettledObserver {
  void settled(Withdrawal withdrawal, Duration latency);

  static WithdrawalSettledObserver noop() {
    return (withdrawal, latency) -> {};
  }
}
