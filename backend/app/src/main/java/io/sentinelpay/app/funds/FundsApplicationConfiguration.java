package io.sentinelpay.app.funds;

import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.DepositAddressRegistry;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.funds.FundsEventRecorder;
import io.sentinelpay.funds.FundsStore;
import io.sentinelpay.funds.InMemoryAssetRegistry;
import io.sentinelpay.funds.InMemoryDepositAddressRegistry;
import io.sentinelpay.funds.InMemoryFundsStore;
import io.sentinelpay.funds.InMemoryWithdrawalStore;
import io.sentinelpay.funds.OutboxFundsEventRecorder;
import io.sentinelpay.funds.WithdrawalStore;
import io.sentinelpay.payment.OutboxStore;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("!postgres")
@EnableConfigurationProperties(FundsProperties.class)
class FundsApplicationConfiguration {
  @Bean
  AssetRegistry assetRegistry(FundsProperties properties) {
    AssetRegistry assets = new InMemoryAssetRegistry();
    FundsRegistrySeeder.seedAssets(properties, assets);
    return assets;
  }

  @Bean
  DepositAddressRegistry depositAddressRegistry(
      FundsProperties properties, AssetRegistry assetRegistry) {
    DepositAddressRegistry addresses = new InMemoryDepositAddressRegistry();
    FundsRegistrySeeder.seedAddresses(properties, addresses);
    return addresses;
  }

  @Bean
  FundsStore fundsStore() {
    return new InMemoryFundsStore();
  }

  @Bean
  WithdrawalStore withdrawalStore() {
    return new InMemoryWithdrawalStore();
  }

  @Bean
  FundsEventRecorder fundsEventRecorder(OutboxStore outboxStore) {
    return new OutboxFundsEventRecorder(outboxStore);
  }

  @Bean
  DepositService depositService(
      AssetRegistry assets,
      DepositAddressRegistry addresses,
      FundsStore store,
      FundsEventRecorder events,
      Clock paymentClock) {
    return new DepositService(
        assets,
        addresses,
        store,
        events,
        io.sentinelpay.payment.TransactionRunner.direct(),
        paymentClock);
  }
}
