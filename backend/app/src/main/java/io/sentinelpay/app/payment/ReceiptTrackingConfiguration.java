package io.sentinelpay.app.payment;

import io.sentinelpay.app.chain.ChainProperties;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.payment.OutboxRecorder;
import io.sentinelpay.payment.PaymentFinalizedObserver;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.ReceiptTrackingWorker;
import io.sentinelpay.payment.TransactionRunner;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Opt-in runtime receipt/finality polling for explicit local or testnet chain profiles. */
@Configuration(proxyBeanMethods = false)
@Profile({"local", "testnet"})
@EnableScheduling
@ConditionalOnProperty(
    prefix = "sentinelpay.receipt-tracking",
    name = "enabled",
    havingValue = "true")
class ReceiptTrackingConfiguration {
  @Bean
  ReceiptTrackingWorker receiptTrackingWorker(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      TransactionRuntimeStore runtimeStore,
      ChainGateway gateway,
      ChainProperties chainProperties,
      @Value("${sentinelpay.receipt-tracking.timeout:30s}") Duration receiptTimeout,
      OutboxRecorder outboxRecorder,
      PaymentFinalizedObserver finalizationObserver,
      ObjectProvider<TransactionRunner> transactionRunner,
      Clock paymentClock) {
    return new ReceiptTrackingWorker(
        payments,
        authorization,
        transactions,
        gateway,
        chainProperties.getFinalityConfirmations(),
        receiptTimeout,
        outboxRecorder,
        finalizationObserver,
        transactionRunner.getIfAvailable(TransactionRunner::direct),
        runtimeStore,
        paymentClock);
  }

  @Bean
  PaymentReceiptTrackingScheduler paymentReceiptTrackingScheduler(
      PaymentIntentRepository payments,
      ReceiptTrackingWorker tracker,
      OperationalObservation observations) {
    return new PaymentReceiptTrackingScheduler(payments, tracker, observations);
  }
}
