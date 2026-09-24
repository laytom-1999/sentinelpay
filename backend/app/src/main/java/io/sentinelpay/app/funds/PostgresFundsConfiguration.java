package io.sentinelpay.app.funds;

import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.DepositAddressRegistry;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.funds.FundsEventRecorder;
import io.sentinelpay.funds.FundsStore;
import io.sentinelpay.funds.JdbcAssetRegistry;
import io.sentinelpay.funds.JdbcDepositAddressRegistry;
import io.sentinelpay.funds.JdbcFundsStore;
import io.sentinelpay.funds.JdbcWithdrawalStore;
import io.sentinelpay.funds.OutboxFundsEventRecorder;
import io.sentinelpay.funds.WithdrawalStore;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.payment.OutboxStore;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("postgres")
@EnableConfigurationProperties(FundsProperties.class)
class PostgresFundsConfiguration {
  @Bean
  AssetRegistry assetRegistry(
      JdbcTransactionManager transactions, FundsProperties properties) {
    AssetRegistry assets = new JdbcAssetRegistry(transactions);
    FundsRegistrySeeder.seedAssets(properties, assets);
    return assets;
  }

  @Bean
  DepositAddressRegistry depositAddressRegistry(
      JdbcTransactionManager transactions, FundsProperties properties) {
    DepositAddressRegistry addresses = new JdbcDepositAddressRegistry(transactions);
    FundsRegistrySeeder.seedAddresses(properties, addresses);
    return addresses;
  }

  @Bean
  FundsStore fundsStore(JdbcTransactionManager transactions) {
    return new JdbcFundsStore(transactions);
  }

  @Bean
  WithdrawalStore withdrawalStore(JdbcTransactionManager transactions) {
    return new JdbcWithdrawalStore(transactions);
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
      JdbcTransactionManager transactions,
      Clock paymentClock) {
    return new DepositService(assets, addresses, store, events, transactions, paymentClock);
  }
}
