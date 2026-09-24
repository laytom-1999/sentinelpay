package io.sentinelpay.app.funds;

import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.funds.WithdrawalService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@Profile({"local", "testnet"})
@EnableScheduling
@ConditionalOnProperty(
    prefix = "sentinelpay.withdrawals",
    name = "tracking-enabled",
    havingValue = "true")
class WithdrawalTrackingConfiguration {
  @Bean
  WithdrawalTrackingWorker withdrawalTrackingWorker(
      WithdrawalService withdrawals, OperationalObservation observations) {
    return new WithdrawalTrackingWorker(withdrawals, observations);
  }

  static final class WithdrawalTrackingWorker {
    private final WithdrawalService withdrawals;
    private final OperationalObservation observations;

    WithdrawalTrackingWorker(
        WithdrawalService withdrawals, OperationalObservation observations) {
      this.withdrawals = withdrawals;
      this.observations = observations;
    }

    @Scheduled(fixedDelayString = "${sentinelpay.withdrawals.poll-delay-ms:1000}")
    void track() {
      observations.observe(
          "sentinelpay.withdrawal.lifecycle", "track", withdrawals::trackPending);
    }
  }
}
