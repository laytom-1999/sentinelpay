package io.sentinelpay.payment;

import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Application service for payment creation and reads. It does not submit chain transactions. */
public final class PaymentApplicationService {
  private final PaymentIntentRepository payments;
  private final AuthorizationService authorization;
  private final OutboxRecorder outboxRecorder;
  private final TransactionRunner transactions;
  private final Clock clock;

  public PaymentApplicationService(
      PaymentIntentRepository payments, AuthorizationService authorization, Clock clock) {
    this(payments, authorization, OutboxRecorder.noop(), clock);
  }

  public PaymentApplicationService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      OutboxRecorder outboxRecorder,
      Clock clock) {
    this(payments, authorization, outboxRecorder, TransactionRunner.direct(), clock);
  }

  public PaymentApplicationService(
      PaymentIntentRepository payments,
      AuthorizationService authorization,
      OutboxRecorder outboxRecorder,
      TransactionRunner transactions,
      Clock clock) {
    this.payments = Objects.requireNonNull(payments, "payment repository must not be null");
    this.authorization = Objects.requireNonNull(authorization, "authorization service must not be null");
    this.outboxRecorder = Objects.requireNonNull(outboxRecorder, "outbox recorder must not be null");
    this.transactions = Objects.requireNonNull(transactions, "transaction runner must not be null");
    this.clock = Objects.requireNonNull(clock, "clock must not be null");
  }

  public PaymentCreationResult create(ActorPrincipal actor, CreatePaymentCommand command) {
    Objects.requireNonNull(actor, "actor must not be null");
    Objects.requireNonNull(command, "create payment command must not be null");
    authorization.authorize(actor, command.merchantId().value(), AccessAction.CREATE_PAYMENT);

    RequestHash requestHash = RequestHash.sha256OfCanonicalUtf8(canonicalRequest(command));
    PaymentIntent candidate =
        PaymentIntent.create(
            new PaymentId(UUID.randomUUID()),
            command.merchantId(),
            command.idempotencyKey(),
            requestHash,
            command.chainId(),
            command.token(),
            command.amount(),
            command.recipient(),
            clock.instant(),
            actor.actorType());

    return transactions.required(
        () -> {
          Optional<PaymentIntent> existing = payments.insertIfAbsent(candidate);
          if (existing.isEmpty()) {
            outboxRecorder.record(candidate, OutboxEventType.PAYMENT_CREATED_V1, clock.instant());
            return new PaymentCreationResult(candidate, true);
          }
          if (IdempotencyPolicy.evaluate(existing.get().requestHash(), requestHash)
              == IdempotencyDecision.REPLAY_ORIGINAL) {
            return new PaymentCreationResult(existing.get(), false);
          }
          throw new IdempotencyKeyReusedException();
        });
  }

  public Optional<PaymentIntent> find(ActorPrincipal actor, String merchantId, UUID paymentId) {
    Objects.requireNonNull(actor, "actor must not be null");
    Objects.requireNonNull(merchantId, "merchant ID must not be null");
    Objects.requireNonNull(paymentId, "payment ID must not be null");
    authorization.authorize(actor, merchantId, AccessAction.READ_PAYMENT);
    return payments.findByMerchantIdAndId(merchantId, paymentId);
  }

  /** Merchant-scoped listing for operational consoles, newest first. */
  public List<PaymentIntent> list(ActorPrincipal actor, String merchantId) {
    Objects.requireNonNull(actor, "actor must not be null");
    Objects.requireNonNull(merchantId, "merchant ID must not be null");
    authorization.authorize(actor, merchantId, AccessAction.READ_PAYMENT);
    return payments.findByMerchantId(merchantId);
  }

  private static String canonicalRequest(CreatePaymentCommand command) {
    return """
        {"merchantId":"%s","chainId":"%d","tokenAddress":"%s","tokenDecimals":%d,"amountAtomic":"%s","recipient":"%s"}
        """
        .formatted(
            command.merchantId().value(),
            command.chainId().value(),
            command.token().address().canonical(),
            command.token().decimals(),
            command.amount().value(),
            command.recipient().canonical())
        .strip();
  }
}
