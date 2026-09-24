package io.sentinelpay.app.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.funds.FundsStore;
import io.sentinelpay.funds.LedgerAccountType;
import io.sentinelpay.funds.WithdrawalSettledObserver;
import io.sentinelpay.funds.WithdrawalStatus;
import io.sentinelpay.funds.WithdrawalStore;
import io.sentinelpay.payment.InMemoryProcessedEventStore;
import io.sentinelpay.payment.OutboxStore;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.PaymentFinalizedObserver;
import io.sentinelpay.payment.ProcessedEventStore;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Operational gauges for the troubleshooting dashboard. Every gauge is an aggregate count; no
 * merchant-identifying payload leaves the process through metrics.
 */
@Configuration
class ObservabilityConfiguration {
  static final String PAYMENTS_BY_STATUS_METRIC = "sentinelpay.payments.by.status";
  static final String OUTBOX_BACKLOG_METRIC = "sentinelpay.outbox.backlog";
  static final String OPEN_CASES_METRIC = "sentinelpay.reconciliation.cases.open";
  static final String PROCESSED_EVENTS_METRIC = "sentinelpay.processed.events";
  static final String FINALIZATION_LATENCY_METRIC = "sentinelpay.payment.finalization.latency";
  static final String FUNDS_BALANCE_METRIC = "sentinelpay.funds.balance.atomic";
  static final String WITHDRAWALS_BY_STATUS_METRIC = "sentinelpay.withdrawals.by.status";
  static final String WITHDRAWAL_SETTLEMENT_LATENCY_METRIC =
      "sentinelpay.withdrawal.settlement.latency";

  @Bean
  OperationalObservation operationalObservation(ObservationRegistry observationRegistry) {
    return new OperationalObservation(observationRegistry);
  }

  @Bean
  ChainIndexerMetrics chainIndexerMetrics(MeterRegistry meterRegistry) {
    return new ChainIndexerMetrics(meterRegistry);
  }

  @Bean
  @Profile("!postgres")
  ProcessedEventStore processedEventStore() {
    return new InMemoryProcessedEventStore();
  }

  @Bean
  Timer finalizationLatencyTimer(MeterRegistry meterRegistry) {
    return Timer.builder(FINALIZATION_LATENCY_METRIC)
        .description("Time from payment creation to FINALIZED")
        .register(meterRegistry);
  }

  @Bean
  PaymentFinalizedObserver paymentFinalizedObserver(Timer finalizationLatencyTimer) {
    return (payment, latency) -> finalizationLatencyTimer.record(latency);
  }

  @Bean
  Timer withdrawalSettlementLatencyTimer(MeterRegistry meterRegistry) {
    return Timer.builder(WITHDRAWAL_SETTLEMENT_LATENCY_METRIC)
        .description("Time from withdrawal creation to final settlement")
        .register(meterRegistry);
  }

  @Bean
  WithdrawalSettledObserver withdrawalSettledObserver(
      Timer withdrawalSettlementLatencyTimer) {
    return (withdrawal, latency) -> withdrawalSettlementLatencyTimer.record(latency);
  }

  @Bean
  MeterBinder operationalMetrics(
      PaymentIntentRepository payments,
      OutboxStore outboxStore,
      ReconciliationCaseStore reconciliationCases,
      ProcessedEventStore processedEvents,
      FundsStore funds,
      WithdrawalStore withdrawals) {
    return registry -> {
      for (PaymentStatus status : PaymentStatus.values()) {
        Gauge.builder(PAYMENTS_BY_STATUS_METRIC, payments, repository ->
                repository.listAllForOperationalMetrics().stream()
                    .filter(payment -> payment.status() == status)
                    .count())
            .tag("status", status.name())
            .description("Payments currently in each lifecycle status")
            .register(registry);
      }
      Gauge.builder(OUTBOX_BACKLOG_METRIC, outboxStore, store -> store.unpublishedCount())
          .description("Outbox rows not yet published")
          .register(registry);
      Gauge.builder(OPEN_CASES_METRIC, reconciliationCases, ReconciliationCaseStore::countOpen)
          .description("Reconciliation cases that are not resolved")
          .register(registry);
      for (LedgerAccountType accountType :
          new LedgerAccountType[] {
            LedgerAccountType.MERCHANT_AVAILABLE, LedgerAccountType.MERCHANT_FROZEN
          }) {
        Gauge.builder(
                FUNDS_BALANCE_METRIC,
                funds,
                store -> store.totalBalance(accountType).doubleValue())
            .tag("account", accountType.name())
            .description("Aggregate atomic-unit funds by merchant account type")
            .register(registry);
      }
      for (WithdrawalStatus status : WithdrawalStatus.values()) {
        Gauge.builder(
                WITHDRAWALS_BY_STATUS_METRIC,
                withdrawals,
                store -> store.countByStatus(status))
            .tag("status", status.name())
            .description("Withdrawals currently in each lifecycle status")
            .register(registry);
      }
      for (String outcome : new String[] {"APPLIED", "DUPLICATE_SKIPPED", "OUT_OF_ORDER_REJECTED"}) {
        Gauge.builder(PROCESSED_EVENTS_METRIC, processedEvents, store -> store.countByOutcome(outcome))
            .tag("outcome", outcome)
            .description("Processed event ledger counts per outcome")
            .register(registry);
      }
    };
  }
}
