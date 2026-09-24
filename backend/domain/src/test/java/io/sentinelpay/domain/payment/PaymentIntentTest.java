package io.sentinelpay.domain.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.event.PaymentTimelineEventType;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PaymentIntentTest {
  @Test
  void createsWithADerivedReferenceAndAnAppendOnlyCreatedTimelineEntry() {
    PaymentIntent payment = newPayment();

    assertEquals(PaymentStatus.CREATED, payment.status());
    assertEquals("payment:" + payment.id().value(), payment.paymentReference());
    assertEquals(1, payment.timeline().size());
    assertEquals(PaymentTimelineEventType.PAYMENT_CREATED, payment.timeline().getFirst().type());
  }

  @Test
  void acceptsOnlyConfiguredStateTransitions() {
    PaymentIntent payment = newPayment();

    assertThrows(
        InvalidPaymentStateTransitionException.class,
        () -> payment.transitionTo(PaymentStatus.CONFIRMED, ActorType.SERVICE_ACCOUNT, Instant.parse("2026-07-30T00:01:00Z")));

    payment.transitionTo(
        PaymentStatus.SUBMISSION_REQUESTED,
        ActorType.SERVICE_ACCOUNT,
        Instant.parse("2026-07-30T00:01:00Z"));

    assertEquals(PaymentStatus.SUBMISSION_REQUESTED, payment.status());
    assertEquals(2, payment.timeline().size());
  }

  @Test
  void retainsLegacyAndNewChainEvidenceTimelineEvents() {
    PaymentIntent payment = newPayment();
    Instant submittedAt = Instant.parse("2026-07-30T00:01:00Z");

    payment.transitionTo(PaymentStatus.SUBMISSION_REQUESTED, ActorType.SERVICE_ACCOUNT, submittedAt);
    payment.transitionTo(PaymentStatus.SUBMITTED, ActorType.SERVICE_ACCOUNT, submittedAt.plusSeconds(1));
    payment.transitionTo(PaymentStatus.CONFIRMED, ActorType.SERVICE_ACCOUNT, submittedAt.plusSeconds(2));
    payment.transitionTo(PaymentStatus.FINALIZED, ActorType.SERVICE_ACCOUNT, submittedAt.plusSeconds(3));
    payment.transitionTo(PaymentStatus.REORGED, ActorType.SERVICE_ACCOUNT, submittedAt.plusSeconds(4));

    assertEquals(
        java.util.List.of(
            PaymentTimelineEventType.PAYMENT_CREATED,
            PaymentTimelineEventType.PAYMENT_SUBMISSION_REQUESTED,
            PaymentTimelineEventType.TRANSACTION_SUBMITTED,
            PaymentTimelineEventType.TRANSACTION_CONFIRMED,
            PaymentTimelineEventType.CHAIN_EVENT_OBSERVED,
            PaymentTimelineEventType.PAYMENT_FINALIZED,
            PaymentTimelineEventType.FINALITY_REACHED,
            PaymentTimelineEventType.TRANSACTION_REORGED,
            PaymentTimelineEventType.REORG_DETECTED),
        payment.timeline().stream().map(PaymentTimelineEntry::type).toList());
    assertEquals(PaymentStatus.REORGED, payment.status());
  }

  private static PaymentIntent newPayment() {
    return PaymentIntent.create(
        new PaymentId(UUID.fromString("00000000-0000-0000-0000-000000000001")),
        new MerchantId("demo-merchant"),
        new IdempotencyKey("payment-intent-test-key-0001"),
        RequestHash.sha256OfCanonicalUtf8("payment-request"),
        new ChainId(31337),
        new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount("12500000"),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"),
        Instant.parse("2026-07-30T00:00:00Z"),
        ActorType.SERVICE_ACCOUNT);
  }
}
