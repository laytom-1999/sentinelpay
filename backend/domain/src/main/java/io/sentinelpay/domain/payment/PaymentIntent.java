package io.sentinelpay.domain.payment;

import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.event.PaymentTimelineEventType;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Payment aggregate. Only this class can change its lifecycle state or append a payment timeline
 * fact.
 */
public final class PaymentIntent {
  private static final Map<PaymentStatus, Set<PaymentStatus>> ALLOWED_TRANSITIONS = transitions();

  private final PaymentId id;
  private final MerchantId merchantId;
  private final IdempotencyKey idempotencyKey;
  private final RequestHash requestHash;
  private final ChainId chainId;
  private final Token token;
  private final AtomicAmount amount;
  private final EvmAddress recipient;
  private final String paymentReference;
  private final Instant createdAt;
  private final List<PaymentTimelineEntry> timeline;

  private PaymentStatus status;
  private Instant updatedAt;

  private PaymentIntent(
      PaymentId id,
      MerchantId merchantId,
      IdempotencyKey idempotencyKey,
      RequestHash requestHash,
      ChainId chainId,
      Token token,
      AtomicAmount amount,
      EvmAddress recipient,
      Instant createdAt,
      ActorType actorType,
      boolean appendCreatedTimeline) {
    this.id = Objects.requireNonNull(id, "payment ID must not be null");
    this.merchantId = Objects.requireNonNull(merchantId, "merchant ID must not be null");
    this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotency key must not be null");
    this.requestHash = Objects.requireNonNull(requestHash, "request hash must not be null");
    this.chainId = Objects.requireNonNull(chainId, "chain ID must not be null");
    this.token = Objects.requireNonNull(token, "token must not be null");
    this.amount = Objects.requireNonNull(amount, "amount must not be null");
    this.recipient = Objects.requireNonNull(recipient, "recipient must not be null");
    this.createdAt = Objects.requireNonNull(createdAt, "created time must not be null");
    if (!amount.isPositive()) {
      throw new IllegalArgumentException("Payment amount must be positive");
    }

    this.paymentReference = "payment:" + id.value();
    this.status = PaymentStatus.CREATED;
    this.updatedAt = createdAt;
    this.timeline = new ArrayList<>();
    if (appendCreatedTimeline) {
      append(
          PaymentTimelineEventType.PAYMENT_CREATED,
          Objects.requireNonNull(actorType, "actor type must not be null"),
          createdAt,
          null);
    }
  }

  public static PaymentIntent create(
      PaymentId id,
      MerchantId merchantId,
      IdempotencyKey idempotencyKey,
      RequestHash requestHash,
      ChainId chainId,
      Token token,
      AtomicAmount amount,
      EvmAddress recipient,
      Instant createdAt,
      ActorType actorType) {
    return new PaymentIntent(
        id,
        merchantId,
        idempotencyKey,
        requestHash,
        chainId,
        token,
        amount,
        recipient,
        createdAt,
        actorType,
        true);
  }

  /** Rebuilds an aggregate from the append-only persistence representation. */
  public static PaymentIntent restore(
      PaymentId id,
      MerchantId merchantId,
      IdempotencyKey idempotencyKey,
      RequestHash requestHash,
      ChainId chainId,
      Token token,
      AtomicAmount amount,
      EvmAddress recipient,
      PaymentStatus status,
      Instant createdAt,
      Instant updatedAt,
      List<PaymentTimelineEntry> timeline) {
    Objects.requireNonNull(status, "payment status must not be null");
    Objects.requireNonNull(updatedAt, "updated time must not be null");
    Objects.requireNonNull(timeline, "payment timeline must not be null");
    if (updatedAt.isBefore(createdAt) || timeline.isEmpty()) {
      throw new IllegalArgumentException("Persisted payment has invalid timestamps or an empty timeline");
    }
    PaymentIntent restored =
        new PaymentIntent(
            id,
            merchantId,
            idempotencyKey,
            requestHash,
            chainId,
            token,
            amount,
            recipient,
            createdAt,
            null,
            false);
    restored.status = status;
    restored.updatedAt = updatedAt;
    restored.timeline.addAll(timeline);
    return restored;
  }

  public void transitionTo(PaymentStatus target, ActorType actorType, Instant occurredAt) {
    transitionTo(target, actorType, occurredAt, null);
  }

  /** Transitions state and retains the supplied immutable chain or reconciliation evidence reference. */
  public void transitionTo(
      PaymentStatus target, ActorType actorType, Instant occurredAt, String evidenceReference) {
    Objects.requireNonNull(target, "target payment status must not be null");
    Objects.requireNonNull(actorType, "actor type must not be null");
    Objects.requireNonNull(occurredAt, "transition time must not be null");
    if (!ALLOWED_TRANSITIONS.getOrDefault(status, Set.of()).contains(target)) {
      throw new InvalidPaymentStateTransitionException(status, target);
    }
    if (occurredAt.isBefore(updatedAt)) {
      throw new IllegalArgumentException("Payment transitions must not move backwards in time");
    }

    status = target;
    updatedAt = occurredAt;
    append(eventTypeFor(target), actorType, occurredAt, evidenceReference);
    PaymentTimelineEventType supplemental = supplementalEventTypeFor(target);
    if (supplemental != null) {
      append(supplemental, actorType, occurredAt, evidenceReference);
    }
  }

  public PaymentId id() {
    return id;
  }

  public MerchantId merchantId() {
    return merchantId;
  }

  public IdempotencyKey idempotencyKey() {
    return idempotencyKey;
  }

  public RequestHash requestHash() {
    return requestHash;
  }

  public ChainId chainId() {
    return chainId;
  }

  public Token token() {
    return token;
  }

  public AtomicAmount amount() {
    return amount;
  }

  public EvmAddress recipient() {
    return recipient;
  }

  public String paymentReference() {
    return paymentReference;
  }

  public PaymentStatus status() {
    return status;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  public List<PaymentTimelineEntry> timeline() {
    return List.copyOf(timeline);
  }

  private void append(
      PaymentTimelineEventType type,
      ActorType actorType,
      Instant occurredAt,
      String evidenceReference) {
    timeline.add(
        new PaymentTimelineEntry(
            java.util.UUID.randomUUID(), type, status, occurredAt, actorType, evidenceReference));
  }

  private static PaymentTimelineEventType eventTypeFor(PaymentStatus target) {
    return switch (target) {
      case SUBMISSION_REQUESTED -> PaymentTimelineEventType.PAYMENT_SUBMISSION_REQUESTED;
      case BROADCAST_UNKNOWN -> PaymentTimelineEventType.TRANSACTION_BROADCAST_UNKNOWN;
      case SUBMITTED -> PaymentTimelineEventType.TRANSACTION_SUBMITTED;
      case SUBMISSION_FAILED -> PaymentTimelineEventType.PAYMENT_SUBMISSION_FAILED;
      case CONFIRMED -> PaymentTimelineEventType.TRANSACTION_CONFIRMED;
      case FINALIZED -> PaymentTimelineEventType.PAYMENT_FINALIZED;
      case EXPIRED -> PaymentTimelineEventType.PAYMENT_EXPIRED;
      case REORGED -> PaymentTimelineEventType.TRANSACTION_REORGED;
      case RECONCILIATION_REQUIRED -> PaymentTimelineEventType.PAYMENT_RECONCILIATION_OPENED;
      case MANUALLY_RESOLVED -> PaymentTimelineEventType.PAYMENT_MANUALLY_RESOLVED;
      case CREATED -> throw new IllegalArgumentException("Payment cannot transition to CREATED");
    };
  }

  private static PaymentTimelineEventType supplementalEventTypeFor(PaymentStatus target) {
    return switch (target) {
      case CONFIRMED -> PaymentTimelineEventType.CHAIN_EVENT_OBSERVED;
      case REORGED -> PaymentTimelineEventType.REORG_DETECTED;
      case FINALIZED -> PaymentTimelineEventType.FINALITY_REACHED;
      default -> null;
    };
  }

  private static Map<PaymentStatus, Set<PaymentStatus>> transitions() {
    Map<PaymentStatus, Set<PaymentStatus>> transitions = new EnumMap<>(PaymentStatus.class);
    transitions.put(PaymentStatus.CREATED, Set.of(PaymentStatus.SUBMISSION_REQUESTED));
    transitions.put(
        PaymentStatus.SUBMISSION_REQUESTED,
        Set.of(
            PaymentStatus.SUBMITTED,
            PaymentStatus.BROADCAST_UNKNOWN,
            PaymentStatus.SUBMISSION_FAILED));
    transitions.put(
        PaymentStatus.BROADCAST_UNKNOWN,
        Set.of(
            PaymentStatus.SUBMITTED,
            PaymentStatus.SUBMISSION_FAILED,
            PaymentStatus.RECONCILIATION_REQUIRED));
    transitions.put(PaymentStatus.SUBMITTED, Set.of(PaymentStatus.CONFIRMED, PaymentStatus.EXPIRED));
    transitions.put(PaymentStatus.CONFIRMED, Set.of(PaymentStatus.FINALIZED, PaymentStatus.REORGED));
    transitions.put(PaymentStatus.FINALIZED, Set.of(PaymentStatus.REORGED));
    transitions.put(
        PaymentStatus.REORGED,
        Set.of(PaymentStatus.SUBMITTED, PaymentStatus.RECONCILIATION_REQUIRED));
    transitions.put(PaymentStatus.SUBMISSION_FAILED, Set.of(PaymentStatus.RECONCILIATION_REQUIRED));
    transitions.put(PaymentStatus.EXPIRED, Set.of(PaymentStatus.RECONCILIATION_REQUIRED));
    transitions.put(
        PaymentStatus.RECONCILIATION_REQUIRED, Set.of(PaymentStatus.MANUALLY_RESOLVED));
    return Map.copyOf(transitions);
  }
}
