package io.sentinelpay.payment;

import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.ChainSubmission;
import io.sentinelpay.chain.gateway.PaymentRouterRequestFactory;
import io.sentinelpay.chain.gateway.PaymentTransactionRequest;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.InMemoryTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionExecutionResult;
import io.sentinelpay.chain.transaction.TransactionExecutionService;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Orchestrates persisted approval and payment operations. Unknown broadcast results retain signed
 * bytes and nonce ownership and are recovered by local hash before any same-byte rebroadcast.
 */
public final class PaymentSubmissionService {
  private static final Duration DEFAULT_APPROVAL_RECEIPT_TIMEOUT = Duration.ofSeconds(30);

  private final PaymentIntentRepository payments;
  private final AuthorizationService authorization;
  private final ChainTransactionStore transactions;
  private final ChainGateway gateway;
  private final TransactionExecutionService transactionRuntime;
  private final PaymentRouterRequestFactory requestFactory;
  private final EvmAddress routerAddress;
  private final EvmAddress signerAddress;
  private final OutboxRecorder outboxRecorder;
  private final TransactionRunner transactionRunner;
  private final TransactionFeePolicy feePolicy;
  private final Duration approvalReceiptTimeout;
  private final Clock clock;

  public PaymentSubmissionService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      EvmAddress routerAddress,
      EvmAddress signerAddress,
      Clock clock) {
    this(
        payments,
        authorization,
        transactions,
        new InMemoryTransactionRuntimeStore(),
        gateway,
        routerAddress,
        signerAddress,
        OutboxRecorder.noop(),
        TransactionRunner.direct(),
        TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        DEFAULT_APPROVAL_RECEIPT_TIMEOUT,
        clock);
  }

  public PaymentSubmissionService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      EvmAddress routerAddress,
      EvmAddress signerAddress,
      OutboxRecorder outboxRecorder,
      Clock clock) {
    this(
        payments,
        authorization,
        transactions,
        new InMemoryTransactionRuntimeStore(),
        gateway,
        routerAddress,
        signerAddress,
        outboxRecorder,
        TransactionRunner.direct(),
        TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        DEFAULT_APPROVAL_RECEIPT_TIMEOUT,
        clock);
  }

  public PaymentSubmissionService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      ChainGateway gateway,
      EvmAddress routerAddress,
      EvmAddress signerAddress,
      OutboxRecorder outboxRecorder,
      TransactionRunner transactionRunner,
      Clock clock) {
    this(
        payments,
        authorization,
        transactions,
        new InMemoryTransactionRuntimeStore(),
        gateway,
        routerAddress,
        signerAddress,
        outboxRecorder,
        transactionRunner,
        TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        DEFAULT_APPROVAL_RECEIPT_TIMEOUT,
        clock);
  }

  public PaymentSubmissionService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      ChainTransactionStore transactions,
      TransactionRuntimeStore runtimeStore,
      ChainGateway gateway,
      EvmAddress routerAddress,
      EvmAddress signerAddress,
      OutboxRecorder outboxRecorder,
      TransactionRunner transactionRunner,
      TransactionFeePolicy feePolicy,
      Duration approvalReceiptTimeout,
      Clock clock) {
    this.payments = Objects.requireNonNull(payments, "Payment repository must not be null");
    this.authorization =
        Objects.requireNonNull(authorization, "Authorization service must not be null");
    this.transactions = Objects.requireNonNull(transactions, "Transaction store must not be null");
    this.gateway = Objects.requireNonNull(gateway, "Chain gateway must not be null");
    this.transactionRuntime =
        new TransactionExecutionService(
            Objects.requireNonNull(runtimeStore, "Runtime store must not be null"), gateway, clock);
    this.requestFactory = new PaymentRouterRequestFactory();
    this.routerAddress = Objects.requireNonNull(routerAddress, "Router address must not be null");
    this.signerAddress = Objects.requireNonNull(signerAddress, "Signer address must not be null");
    this.outboxRecorder = Objects.requireNonNull(outboxRecorder, "Outbox recorder must not be null");
    this.transactionRunner =
        Objects.requireNonNull(transactionRunner, "Transaction runner must not be null");
    this.feePolicy = Objects.requireNonNull(feePolicy, "Fee policy must not be null");
    this.approvalReceiptTimeout =
        Objects.requireNonNull(approvalReceiptTimeout, "Approval timeout must not be null");
    if (approvalReceiptTimeout.isNegative() || approvalReceiptTimeout.isZero()) {
      throw new IllegalArgumentException("Approval receipt timeout must be positive");
    }
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  public Optional<PaymentIntent> submit(
      ActorPrincipal actor, MerchantId merchantId, PaymentId paymentId) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(paymentId, "Payment ID must not be null");
    authorization.authorize(actor, merchantId.value(), AccessAction.CREATE_PAYMENT);
    if (!gateway.submissionEnabled()) {
      throw new ChainGatewayException(
          "CHAIN_SUBMISSION_DISABLED", "Chain submission is disabled for the active profile");
    }
    Optional<PaymentIntent> payment =
        payments.findByMerchantIdAndId(merchantId.value(), paymentId.value());
    payment.ifPresent(value -> submitExisting(value, actor.actorType()));
    return payment;
  }

  private void submitExisting(PaymentIntent payment, ActorType actorType) {
    if (payment.status() == PaymentStatus.CREATED) {
      payment.transitionTo(PaymentStatus.SUBMISSION_REQUESTED, actorType, clock.instant());
      persistWithEvent(payment, OutboxEventType.PAYMENT_SUBMISSION_REQUESTED_V1);
    } else if (payment.status() != PaymentStatus.SUBMISSION_REQUESTED
        && payment.status() != PaymentStatus.BROADCAST_UNKNOWN) {
      throw new IllegalStateException(
          "Only CREATED, SUBMISSION_REQUESTED, or BROADCAST_UNKNOWN payments can be submitted");
    }

    try {
      PaymentTransactionRequest request =
          requestFactory.create(payment, signerAddress, routerAddress);
      TransactionExecutionResult approval =
          execute(
              payment,
              TransactionOperationType.ERC20_APPROVAL,
              request.approvalCall().target(),
              request.approvalCall().data());
      if (approval.outcome() == TransactionExecutionResult.Outcome.BROADCAST_UNKNOWN) {
        markBroadcastUnknown(payment, actorType, approval.attempt());
        return;
      }

      Optional<io.sentinelpay.chain.gateway.ChainReceipt> approvalReceipt =
          waitForReceipt(approval.attempt());
      if (approvalReceipt.isEmpty()) {
        markBroadcastUnknown(payment, actorType, approval.attempt());
        return;
      }
      if (!approvalReceipt.orElseThrow().successful()) {
        transactionRuntime.markDropped(
            approval.attempt().transactionHash(), "APPROVAL_REVERTED");
        markSubmissionFailed(payment, actorType);
        return;
      }
      transactionRuntime.markConfirmed(approval.attempt().transactionHash());

      TransactionExecutionResult paymentExecution =
          execute(
              payment,
              TransactionOperationType.PAYMENT_ROUTER_CALL,
              request.paymentCall().target(),
              request.paymentCall().data());
      if (paymentExecution.outcome() == TransactionExecutionResult.Outcome.BROADCAST_UNKNOWN) {
        markBroadcastUnknown(payment, actorType, paymentExecution.attempt());
        return;
      }
      recordSubmittedPayment(payment, paymentExecution.attempt());
      if (payment.status() != PaymentStatus.SUBMITTED) {
        payment.transitionTo(
            PaymentStatus.SUBMITTED,
            actorType,
            clock.instant(),
            paymentExecution.attempt().transactionHash().value());
        persistWithEvent(payment, OutboxEventType.PAYMENT_TRANSACTION_SUBMITTED_V1);
      }
    } catch (ChainGatewayException exception) {
      if (exception.broadcastUnknown()) {
        markBroadcastUnknown(payment, actorType, null);
      } else {
        markSubmissionFailed(payment, actorType);
      }
    }
  }

  private TransactionExecutionResult execute(
      PaymentIntent payment,
      TransactionOperationType type,
      EvmAddress target,
      String calldata) {
    TransactionOperation operation =
        TransactionOperation.forPayment(
            payment.id(),
            payment.merchantId(),
            type,
            new TransactionCall(
                payment.chainId(),
                signerAddress,
                target,
                BigInteger.ZERO,
                calldata),
            clock.instant());
    return transactionRuntime.execute(operation, feePolicy);
  }

  private Optional<io.sentinelpay.chain.gateway.ChainReceipt> waitForReceipt(
      TransactionAttempt attempt) {
    long deadline = System.nanoTime() + approvalReceiptTimeout.toNanos();
    while (System.nanoTime() < deadline) {
      Optional<io.sentinelpay.chain.gateway.ChainReceipt> receipt =
          gateway.findReceipt(attempt.transactionHash());
      if (receipt.isPresent()) {
        return receipt;
      }
      try {
        Thread.sleep(200);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        throw new ChainGatewayException(
            "APPROVAL_WAIT_INTERRUPTED", "Approval receipt wait was interrupted");
      }
    }
    return Optional.empty();
  }

  private void recordSubmittedPayment(PaymentIntent payment, TransactionAttempt attempt) {
    ChainSubmission submission =
        new ChainSubmission(
            attempt.transactionHash(), signerAddress, attempt.nonce(), attempt.updatedAt());
    transactions.recordSubmitted(ChainTransaction.submitted(payment, submission));
  }

  private void markBroadcastUnknown(
      PaymentIntent payment, ActorType actorType, TransactionAttempt attempt) {
    if (payment.status() == PaymentStatus.SUBMISSION_REQUESTED) {
      String evidence = attempt == null || attempt.transactionHash() == null
          ? null
          : attempt.transactionHash().value();
      payment.transitionTo(
          PaymentStatus.BROADCAST_UNKNOWN, actorType, clock.instant(), evidence);
      persistWithEvent(payment, OutboxEventType.PAYMENT_BROADCAST_UNKNOWN_V1);
    }
  }

  private void markSubmissionFailed(PaymentIntent payment, ActorType actorType) {
    if (payment.status() == PaymentStatus.SUBMISSION_REQUESTED
        || payment.status() == PaymentStatus.BROADCAST_UNKNOWN) {
      payment.transitionTo(PaymentStatus.SUBMISSION_FAILED, actorType, clock.instant());
      persistWithEvent(payment, OutboxEventType.PAYMENT_REQUIRES_RECONCILIATION_V1);
    }
  }

  private void persistWithEvent(PaymentIntent payment, OutboxEventType eventType) {
    transactionRunner.required(
        () -> {
          payments.save(payment);
          outboxRecorder.record(payment, eventType, clock.instant());
        });
  }
}
