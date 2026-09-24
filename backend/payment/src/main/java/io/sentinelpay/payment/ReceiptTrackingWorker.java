package io.sentinelpay.payment;

import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.TransactionExecutionService;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Polls receipt evidence for submitted payments without retrying, replacing, or broadcasting a transaction. */
public final class ReceiptTrackingWorker {
  private final PaymentIntentRepository payments;
  private final AuthorizationService authorization;
  private final ChainTransactionStore transactions;
  private final ChainGateway gateway;
  private final TransactionExecutionService transactionRuntime;
  private final TransactionRuntimeStore runtimeStore;
  private final int finalityConfirmations;
  private final Duration receiptTimeout;
  private final OutboxRecorder outboxRecorder;
  private final PaymentFinalizedObserver finalizationObserver;
  private final TransactionRunner transactionRunner;
  private final Clock clock;

  public ReceiptTrackingWorker(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      int finalityConfirmations,
      Duration receiptTimeout,
      Clock clock) {
    this(payments, authorization, transactions, gateway, finalityConfirmations, receiptTimeout, OutboxRecorder.noop(), clock);
  }

  public ReceiptTrackingWorker(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      int finalityConfirmations,
      Duration receiptTimeout,
      OutboxRecorder outboxRecorder,
      Clock clock) {
    this(payments, authorization, transactions, gateway, finalityConfirmations, receiptTimeout, outboxRecorder,
        PaymentFinalizedObserver.noop(), clock);
  }

  public ReceiptTrackingWorker(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      int finalityConfirmations,
      Duration receiptTimeout,
      OutboxRecorder outboxRecorder,
      PaymentFinalizedObserver finalizationObserver,
      Clock clock) {
    this(
        payments,
        authorization,
        transactions,
        gateway,
        finalityConfirmations,
        receiptTimeout,
        outboxRecorder,
        finalizationObserver,
        TransactionRunner.direct(),
        null,
        clock);
  }

  public ReceiptTrackingWorker(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      int finalityConfirmations,
      Duration receiptTimeout,
      OutboxRecorder outboxRecorder,
      PaymentFinalizedObserver finalizationObserver,
      TransactionRunner transactionRunner,
      Clock clock) {
    this(
        payments,
        authorization,
        transactions,
        gateway,
        finalityConfirmations,
        receiptTimeout,
        outboxRecorder,
        finalizationObserver,
        transactionRunner,
        null,
        clock);
  }

  public ReceiptTrackingWorker(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      int finalityConfirmations,
      Duration receiptTimeout,
      OutboxRecorder outboxRecorder,
      PaymentFinalizedObserver finalizationObserver,
      TransactionRunner transactionRunner,
      TransactionRuntimeStore runtimeStore,
      Clock clock) {
    this.payments = Objects.requireNonNull(payments, "Payment repository must not be null");
    this.authorization = Objects.requireNonNull(authorization, "Authorization service must not be null");
    this.transactions = Objects.requireNonNull(transactions, "Transaction store must not be null");
    this.gateway = Objects.requireNonNull(gateway, "Chain gateway must not be null");
    this.transactionRuntime =
        runtimeStore == null ? null : new TransactionExecutionService(runtimeStore, gateway, clock);
    this.runtimeStore = runtimeStore;
    if (finalityConfirmations <= 0) {
      throw new IllegalArgumentException("Finality confirmations must be positive");
    }
    this.finalityConfirmations = finalityConfirmations;
    this.receiptTimeout = Objects.requireNonNull(receiptTimeout, "Receipt timeout must not be null");
    if (receiptTimeout.isNegative() || receiptTimeout.isZero()) {
      throw new IllegalArgumentException("Receipt timeout must be positive");
    }
    this.outboxRecorder = Objects.requireNonNull(outboxRecorder, "Outbox recorder must not be null");
    this.finalizationObserver =
        Objects.requireNonNull(finalizationObserver, "Finalization observer must not be null");
    this.transactionRunner =
        Objects.requireNonNull(transactionRunner, "Transaction runner must not be null");
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  public Optional<PaymentIntent> track(ActorPrincipal actor, MerchantId merchantId, PaymentId paymentId) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(paymentId, "Payment ID must not be null");
    authorization.authorize(actor, merchantId.value(), AccessAction.CREATE_PAYMENT);
    Optional<PaymentIntent> payment = payments.findByMerchantIdAndId(merchantId.value(), paymentId.value());
    payment.ifPresent(value -> trackExisting(value, actor.actorType()));
    return payment;
  }

  private void trackExisting(PaymentIntent payment, ActorType actorType) {
    if (payment.status() != PaymentStatus.SUBMITTED) {
      return;
    }
    ChainTransaction transaction =
        transactions
            .findByPaymentId(payment.id())
            .orElseThrow(() -> new IllegalStateException("Submitted payment has no chain transaction evidence"));
    Optional<io.sentinelpay.chain.gateway.ChainReceipt> receipt = gateway.findReceipt(transaction.transactionHash());
    if (receipt.isEmpty()) {
      expireIfTimedOut(payment, transaction, actorType);
      return;
    }

    ChainTransaction withReceipt = transaction.recordReceipt(receipt.get());
    transactions.save(withReceipt);
    String receiptEvidence =
        "receipt:"
            + receipt.get().transactionHash().value()
            + "@"
            + receipt.get().blockHash();
    if (!receipt.get().successful()) {
      markDropped(transaction, "REVERTED");
      payment.transitionTo(PaymentStatus.EXPIRED, actorType, clock.instant(), receiptEvidence);
      persistWithEvents(payment, List.of(OutboxEventType.PAYMENT_REQUIRES_RECONCILIATION_V1));
      return;
    }

    markConfirmed(transaction);
    payment.transitionTo(PaymentStatus.CONFIRMED, actorType, clock.instant(), receiptEvidence);
    List<OutboxEventType> events = new ArrayList<>();
    events.add(OutboxEventType.PAYMENT_TRANSACTION_CONFIRMED_V1);
    BigInteger latestBlock = gateway.latestBlockNumber(payment.chainId());
    if (latestBlock.compareTo(receipt.get().blockNumber()) < 0) {
      throw new IllegalStateException("Latest block number is behind the receipt block number");
    }
    BigInteger confirmations = latestBlock.subtract(receipt.get().blockNumber()).add(BigInteger.ONE);
    if (confirmations.compareTo(BigInteger.valueOf(finalityConfirmations)) >= 0) {
      payment.transitionTo(
          PaymentStatus.FINALIZED,
          actorType,
          clock.instant(),
          "finality:"
              + receipt.get().blockHash()
              + ":latest="
              + latestBlock
              + ":confirmations="
              + confirmations
              + optionalTagEvidence(payment));
      events.add(OutboxEventType.PAYMENT_FINALIZED_V1);
      markFinalized(transaction);
    }
    persistWithEvents(payment, events);
    if (payment.status() == PaymentStatus.FINALIZED) {
      finalizationObserver.finalized(payment, Duration.between(payment.createdAt(), clock.instant()));
    }
  }

  private String optionalTagEvidence(PaymentIntent payment) {
    return gateway
        .finalityTagEvidence(payment.chainId())
        .map(
            evidence ->
                ":rpcSafe="
                    + (evidence.safeBlockNumber() == null
                        ? "unsupported"
                        : evidence.safeBlockNumber())
                    + ":rpcFinalized="
                    + (evidence.finalizedBlockNumber() == null
                        ? "unsupported"
                        : evidence.finalizedBlockNumber()))
        .orElse(":rpcTags=unsupported");
  }

  private void expireIfTimedOut(
      PaymentIntent payment, ChainTransaction transaction, ActorType actorType) {
    if (clock.instant().isAfter(transaction.submittedAt().plus(receiptTimeout))) {
      transactions.save(transaction.expire("RECEIPT_TIMEOUT"));
      markDropped(transaction, "RECEIPT_TIMEOUT");
      payment.transitionTo(PaymentStatus.EXPIRED, actorType, clock.instant());
      persistWithEvents(payment, List.of(OutboxEventType.PAYMENT_REQUIRES_RECONCILIATION_V1));
    }
  }

  private void markConfirmed(ChainTransaction transaction) {
    if (hasRuntimeAttempt(transaction)) {
      transactionRuntime.markConfirmed(transaction.transactionHash());
    }
  }

  private void markFinalized(ChainTransaction transaction) {
    if (hasRuntimeAttempt(transaction)) {
      transactionRuntime.markFinalized(transaction.transactionHash());
    }
  }

  private void markDropped(ChainTransaction transaction, String failureCode) {
    if (hasRuntimeAttempt(transaction)) {
      transactionRuntime.markDropped(transaction.transactionHash(), failureCode);
    }
  }

  private boolean hasRuntimeAttempt(ChainTransaction transaction) {
    return runtimeStore != null && runtimeStore.findAttempt(transaction.transactionHash()).isPresent();
  }

  private void persistWithEvents(PaymentIntent payment, List<OutboxEventType> eventTypes) {
    transactionRunner.required(
        () -> {
          payments.save(payment);
          eventTypes.forEach(eventType -> outboxRecorder.record(payment, eventType, clock.instant()));
        });
  }
}
