package io.sentinelpay.payment;

import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.TransactionOperationStatus;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Projects canonical-chain loss into payment and chain-transaction evidence without broadcasting. */
public final class PaymentReorgProjectionService {
  private final PaymentIntentRepository payments;
  private final ChainTransactionStore transactions;
  private final OutboxRecorder outboxRecorder;
  private final TransactionRunner transactionRunner;
  private final TransactionRuntimeStore runtimeStore;
  private final Clock clock;

  public PaymentReorgProjectionService(
      PaymentIntentRepository payments, ChainTransactionStore transactions, Clock clock) {
    this(payments, transactions, OutboxRecorder.noop(), clock);
  }

  public PaymentReorgProjectionService(
      PaymentIntentRepository payments,
      ChainTransactionStore transactions,
      OutboxRecorder outboxRecorder,
      Clock clock) {
    this(payments, transactions, outboxRecorder, TransactionRunner.direct(), null, clock);
  }

  public PaymentReorgProjectionService(
      PaymentIntentRepository payments,
      ChainTransactionStore transactions,
      OutboxRecorder outboxRecorder,
      TransactionRunner transactionRunner,
      Clock clock) {
    this(payments, transactions, outboxRecorder, transactionRunner, null, clock);
  }

  public PaymentReorgProjectionService(
      PaymentIntentRepository payments,
      ChainTransactionStore transactions,
      OutboxRecorder outboxRecorder,
      TransactionRunner transactionRunner,
      TransactionRuntimeStore runtimeStore,
      Clock clock) {
    this.payments = Objects.requireNonNull(payments, "Payment repository must not be null");
    this.transactions = Objects.requireNonNull(transactions, "Transaction store must not be null");
    this.outboxRecorder = Objects.requireNonNull(outboxRecorder, "Outbox recorder must not be null");
    this.transactionRunner =
        Objects.requireNonNull(transactionRunner, "Transaction runner must not be null");
    this.runtimeStore = runtimeStore;
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  /** Returns the number of payment projections changed by this idempotent reorg application. */
  public int project(ReorgResolution reorg) {
    Objects.requireNonNull(reorg, "Reorg resolution must not be null");
    Map<io.sentinelpay.domain.payment.PaymentId, ChainTransaction> affected = new LinkedHashMap<>();
    for (BlockHeader orphanedBlock : reorg.orphanedBlocks()) {
      transactions
          .findByChainIdAndBlockHash(reorg.chainId(), orphanedBlock.hash())
          .forEach(transaction -> affected.putIfAbsent(transaction.paymentId(), transaction));
    }

    int changed = 0;
    for (ChainTransaction transaction : affected.values()) {
      PaymentIntent payment =
          payments
              .findByMerchantIdAndId(transaction.merchantId().value(), transaction.paymentId().value())
              .orElseThrow(
                  () ->
                      new IllegalStateException(
                          "Chain transaction refers to a missing merchant-scoped payment"));
      if (payment.status() != PaymentStatus.CONFIRMED && payment.status() != PaymentStatus.FINALIZED) {
        continue;
      }
      String evidence = evidenceReference(reorg, transaction);
      transactions.save(transaction.reorg(evidence));
      markRuntimeReorged(transaction, evidence);
      payment.transitionTo(PaymentStatus.REORGED, ActorType.SERVICE_ACCOUNT, clock.instant(), evidence);
      transactionRunner.required(
          () -> {
            payments.save(payment);
            outboxRecorder.record(payment, OutboxEventType.REORG_DETECTED_V1, clock.instant());
          });
      changed++;
    }
    return changed;
  }

  private void markRuntimeReorged(ChainTransaction transaction, String evidence) {
    if (runtimeStore == null) {
      return;
    }
    runtimeStore
        .findAttempt(transaction.transactionHash())
        .ifPresent(
            attempt -> {
              runtimeStore.saveAttempt(attempt.reorged(evidence, clock.instant()));
              runtimeStore
                  .findOperation(attempt.operationId())
                  .ifPresent(
                      operation ->
                          runtimeStore.saveOperation(
                              operation.withStatus(
                                  TransactionOperationStatus.REORGED, clock.instant())));
            });
  }

  private static String evidenceReference(ReorgResolution reorg, ChainTransaction transaction) {
    return "reorg:chain="
        + reorg.chainId().value()
        + ":orphaned="
        + transaction.blockHash()
        + ":ancestor="
        + reorg.commonAncestor().hash();
  }
}
