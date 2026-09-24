package io.sentinelpay.app.payment;

import io.micrometer.core.instrument.MeterRegistry;
import io.sentinelpay.app.chain.ChainProperties;
import io.sentinelpay.app.observability.InstrumentedChainGateway;
import io.sentinelpay.app.observability.InstrumentedTransactionRuntimeStore;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.signing.SigningProvider;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.InMemoryChainTransactionStore;
import io.sentinelpay.chain.transaction.InMemoryTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.payment.InMemoryOutboxStore;
import io.sentinelpay.payment.InMemoryPaymentIntentRepository;
import io.sentinelpay.payment.OutboxRecorder;
import io.sentinelpay.payment.OutboxStore;
import io.sentinelpay.payment.PaymentApplicationService;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.PaymentOutboxRecorder;
import io.sentinelpay.payment.PaymentSubmissionService;
import io.sentinelpay.reconciliation.InMemoryReconciliationCaseStore;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import io.sentinelpay.reconciliation.ReconciliationService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("!postgres")
class PaymentApplicationConfiguration {
  @Bean
  Clock paymentClock() {
    return Clock.systemUTC();
  }

  @Bean
  PaymentIntentRepository paymentIntentRepository() {
    return new InMemoryPaymentIntentRepository();
  }

  @Bean
  OutboxStore outboxStore() {
    return new InMemoryOutboxStore();
  }

  @Bean
  OutboxRecorder outboxRecorder(OutboxStore outboxStore) {
    return new PaymentOutboxRecorder(outboxStore);
  }

  @Bean
  PaymentApplicationService paymentApplicationService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      OutboxRecorder outboxRecorder,
      Clock paymentClock) {
    return new PaymentApplicationService(payments, authorization, outboxRecorder, paymentClock);
  }

  @Bean
  ChainTransactionStore chainTransactionStore() {
    return new InMemoryChainTransactionStore();
  }

  @Bean
  TransactionRuntimeStore transactionRuntimeStore(
      MeterRegistry meterRegistry, OperationalObservation observations) {
    return new InstrumentedTransactionRuntimeStore(
        new InMemoryTransactionRuntimeStore(), meterRegistry, observations);
  }

  @Bean
  ChainGateway chainGateway(
      MeterRegistry meterRegistry,
      OperationalObservation observations,
      ChainProfile chainProfile,
      ChainProperties chainProperties) {
    return new InstrumentedChainGateway(
        ChainGatewaySupport.select(chainProfile, chainProperties), meterRegistry, observations);
  }

  @Bean
  PaymentRuntimeAddresses paymentRuntimeAddresses(
      ChainProfile chainProfile,
      ChainProperties chainProperties,
      SigningProvider signingProvider) {
    return PaymentRuntimeAddresses.resolve(chainProfile, chainProperties, signingProvider);
  }

  @Bean
  PaymentSubmissionService paymentSubmissionService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      TransactionRuntimeStore runtimeStore,
      ChainGateway chainGateway,
      PaymentRuntimeAddresses runtimeAddresses,
      OutboxRecorder outboxRecorder,
      Clock paymentClock) {
    return new PaymentSubmissionService(
        payments,
        authorization,
        transactions,
        runtimeStore,
        chainGateway,
        runtimeAddresses.routerAddress(),
        runtimeAddresses.signerAddress(),
        outboxRecorder,
        io.sentinelpay.payment.TransactionRunner.direct(),
        io.sentinelpay.chain.gateway.TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        java.time.Duration.ofSeconds(30),
        paymentClock);
  }

  @Bean
  ReconciliationCaseStore reconciliationCaseStore() {
    return new InMemoryReconciliationCaseStore();
  }

  @Bean
  ReconciliationService reconciliationService(
      ReconciliationCaseStore reconciliationCaseStore,
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      OutboxRecorder outboxRecorder,
      Clock paymentClock) {
    return new ReconciliationService(
        reconciliationCaseStore, payments, authorization, outboxRecorder, paymentClock);
  }
}
