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
import io.sentinelpay.chain.transaction.JdbcChainTransactionStore;
import io.sentinelpay.chain.transaction.JdbcTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.payment.IdempotentEventConsumer;
import io.sentinelpay.payment.JdbcEventOrderTracker;
import io.sentinelpay.payment.JdbcOutboxStore;
import io.sentinelpay.payment.JdbcPaymentIntentRepository;
import io.sentinelpay.payment.JdbcProcessedEventStore;
import io.sentinelpay.payment.JdbcTransactionManager;
import io.sentinelpay.payment.OutboxRecorder;
import io.sentinelpay.payment.OutboxStore;
import io.sentinelpay.payment.PaymentApplicationService;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.PaymentOutboxRecorder;
import io.sentinelpay.payment.PaymentSubmissionService;
import io.sentinelpay.payment.ProcessedEventStore;
import io.sentinelpay.reconciliation.JdbcReconciliationCaseStore;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import io.sentinelpay.reconciliation.ReconciliationService;
import java.time.Clock;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** PostgreSQL runtime profile. It is opt-in so default/local API tests need no database process. */
@Configuration
@Profile("postgres")
class PostgresPaymentConfiguration {
  @Bean
  Clock paymentClock() {
    return Clock.systemUTC();
  }

  @Bean
  DataSource paymentDataSource(
      @Value("${sentinelpay.payment.postgres.jdbc-url}") String jdbcUrl,
      @Value("${sentinelpay.payment.postgres.username}") String username,
      @Value("${sentinelpay.payment.postgres.password}") String password) {
    PGSimpleDataSource dataSource = new PGSimpleDataSource();
    dataSource.setUrl(jdbcUrl);
    dataSource.setUser(username);
    dataSource.setPassword(password);
    return dataSource;
  }

  @Bean
  Flyway paymentFlyway(DataSource paymentDataSource) {
    Flyway flyway =
        Flyway.configure().dataSource(paymentDataSource).locations("classpath:db/migration").load();
    flyway.migrate();
    return flyway;
  }

  @Bean
  JdbcTransactionManager jdbcTransactionManager(DataSource paymentDataSource, Flyway paymentFlyway) {
    return new JdbcTransactionManager(paymentDataSource);
  }

  @Bean
  PaymentIntentRepository paymentIntentRepository(JdbcTransactionManager transactions) {
    return new JdbcPaymentIntentRepository(transactions);
  }

  @Bean
  OutboxStore outboxStore(JdbcTransactionManager transactions) {
    return new JdbcOutboxStore(transactions);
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
      JdbcTransactionManager transactions,
      Clock paymentClock) {
    return new PaymentApplicationService(
        payments, authorization, outboxRecorder, transactions, paymentClock);
  }

  @Bean
  ChainTransactionStore chainTransactionStore(DataSource paymentDataSource, Flyway paymentFlyway) {
    return new JdbcChainTransactionStore(paymentDataSource);
  }

  @Bean
  TransactionRuntimeStore transactionRuntimeStore(
      DataSource paymentDataSource,
      Flyway paymentFlyway,
      MeterRegistry meterRegistry,
      OperationalObservation observations) {
    return new InstrumentedTransactionRuntimeStore(
        new JdbcTransactionRuntimeStore(paymentDataSource), meterRegistry, observations);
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
      JdbcTransactionManager transactionRunner,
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
        transactionRunner,
        io.sentinelpay.chain.gateway.TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        java.time.Duration.ofSeconds(30),
        paymentClock);
  }

  @Bean
  ReconciliationCaseStore reconciliationCaseStore(JdbcTransactionManager transactions) {
    return new JdbcReconciliationCaseStore(transactions);
  }

  @Bean
  ProcessedEventStore processedEventStore(JdbcTransactionManager transactions) {
    return new JdbcProcessedEventStore(transactions);
  }

  @Bean
  IdempotentEventConsumer.EventOrderTracker eventOrderTracker(
      JdbcTransactionManager transactions) {
    return new JdbcEventOrderTracker(transactions);
  }

  @Bean
  ReconciliationService reconciliationService(
      ReconciliationCaseStore reconciliationCaseStore,
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      OutboxRecorder outboxRecorder,
      JdbcTransactionManager transactions,
      Clock paymentClock) {
    return new ReconciliationService(
        reconciliationCaseStore,
        payments,
        authorization,
        outboxRecorder,
        transactions,
        paymentClock);
  }
}
