package io.sentinelpay.app.funds;

import io.sentinelpay.app.chain.ChainProperties;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.signing.SigningProvider;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.FundsEventRecorder;
import io.sentinelpay.funds.FundsStore;
import io.sentinelpay.funds.WithdrawalPolicy;
import io.sentinelpay.funds.WithdrawalService;
import io.sentinelpay.funds.WithdrawalSettledObserver;
import io.sentinelpay.funds.WithdrawalStore;
import io.sentinelpay.payment.TransactionRunner;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WithdrawalProperties.class)
class WithdrawalConfiguration {
  private static final EvmAddress DISABLED_SIGNER =
      EvmAddress.parse("0x0000000000000000000000000000000000000000");

  @Bean
  WithdrawalPolicy withdrawalPolicy(WithdrawalProperties properties) {
    return new WithdrawalPolicy(properties.getMaximumAmountAtomic());
  }

  @Bean
  WithdrawalService withdrawalService(
      AssetRegistry assets,
      FundsStore funds,
      WithdrawalStore withdrawals,
      FundsEventRecorder events,
      AuthorizationService authorization,
      TransactionRuntimeStore runtimeStore,
      ChainGateway gateway,
      SigningProvider signingProvider,
      ChainProfile profile,
      ChainProperties chainProperties,
      WithdrawalPolicy policy,
      WithdrawalProperties properties,
      ReconciliationCaseStore reconciliationCases,
      ObjectProvider<TransactionRunner> transactionRunner,
      WithdrawalSettledObserver settledObserver,
      Clock paymentClock) {
    int finality =
        profile == ChainProfile.DEFAULT
            ? 1
            : chainProperties.requireConfiguration(profile).finalityConfirmations();
    return new WithdrawalService(
        assets,
        funds,
        withdrawals,
        events,
        authorization,
        runtimeStore,
        gateway,
        signingProvider.address().orElse(DISABLED_SIGNER),
        policy,
        TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        reconciliationCases,
        transactionRunner.getIfAvailable(TransactionRunner::direct),
        settledObserver,
        finality,
        properties.getReceiptTimeout(),
        paymentClock);
  }
}
