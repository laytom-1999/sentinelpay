package io.sentinelpay.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.domain.access.AccessDeniedException;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.InMemoryOutboxStore;
import io.sentinelpay.payment.InMemoryPaymentIntentRepository;
import io.sentinelpay.payment.OutboxRecord;
import io.sentinelpay.payment.PaymentOutboxRecorder;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Receipt timeouts must open an audited case, never silently complete a payment as failed. */
class ReconciliationServiceTest {
  private static final Instant BASE = Instant.parse("2026-07-30T00:00:00Z");
  private static final MerchantId MERCHANT_ID = new MerchantId("demo-merchant");
  private static final ActorPrincipal OPS =
      new ActorPrincipal(
          "ops-operator",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_OPERATOR),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal MERCHANT_API =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Test
  void receiptTimeoutOpensAnOpenCaseAndMovesThePaymentToReconciliationRequired() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.expiredPayment();

    ReconciliationCase opened =
        fixture.service
            .open(
                OPS,
                MERCHANT_ID,
                payment.id(),
                ReconciliationReason.RECEIPT_TIMEOUT,
                "receipt-timeout:tx=0xempty")
            .orElseThrow();

    assertEquals(ReconciliationCaseStatus.OPEN, opened.status());
    assertEquals(PaymentStatus.RECONCILIATION_REQUIRED, fixture.reload(payment).status());
    assertTrue(
        fixture.outbox.snapshot().stream()
            .map(OutboxRecord::eventType)
            .toList()
            .contains(OutboxEventType.PAYMENT_REQUIRES_RECONCILIATION_V1));
  }

  @Test
  void openingTwiceReturnsTheSameCaseWithoutStackingOrDoublePublishing() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.expiredPayment();

    ReconciliationCase first =
        fixture.service
            .open(OPS, MERCHANT_ID, payment.id(), ReconciliationReason.RECEIPT_TIMEOUT, "evidence-a")
            .orElseThrow();
    ReconciliationCase second =
        fixture.service
            .open(OPS, MERCHANT_ID, payment.id(), ReconciliationReason.RECEIPT_TIMEOUT, "evidence-b")
            .orElseThrow();

    assertEquals(first.id(), second.id());
    long reconciliationEvents =
        fixture.outbox.snapshot().stream()
            .filter(record -> record.eventType() == OutboxEventType.PAYMENT_REQUIRES_RECONCILIATION_V1)
            .count();
    assertEquals(1, reconciliationEvents);
  }

  @Test
  void merchantApiActorsCannotOpenReconciliationCases() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.expiredPayment();

    assertThrows(
        AccessDeniedException.class,
        () ->
            fixture.service.open(
                MERCHANT_API, MERCHANT_ID, payment.id(), ReconciliationReason.MANUAL_REQUEST, "manual"));
  }

  @Test
  void actionsAreAuditedAndIllegalTransitionsAreRejected() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.expiredPayment();
    ReconciliationCase opened =
        fixture.service
            .open(OPS, MERCHANT_ID, payment.id(), ReconciliationReason.RECEIPT_TIMEOUT, "evidence")
            .orElseThrow();

    ReconciliationCase investigating =
        fixture.service.applyAction(OPS, opened.id(), ReconciliationCaseStatus.INVESTIGATING, "checking rpc");
    assertThrows(
        InvalidReconciliationTransitionException.class,
        () -> fixture.service.applyAction(OPS, opened.id(), ReconciliationCaseStatus.ACKNOWLEDGED, "late ack"));

    ReconciliationCase resolved =
        fixture.service.applyAction(OPS, investigating.id(), ReconciliationCaseStatus.RESOLVED, "duplicate tx dropped");

    assertEquals(ReconciliationCaseStatus.RESOLVED, resolved.status());
    List<ReconciliationAction> actions = fixture.service.actionsFor(OPS, opened.id());
    assertEquals(
        List.of(ReconciliationCaseStatus.INVESTIGATING, ReconciliationCaseStatus.RESOLVED),
        actions.stream().map(ReconciliationAction::action).toList());
    assertEquals(List.of("ops-operator", "ops-operator"), actions.stream().map(ReconciliationAction::operatorId).toList());
    assertEquals(PaymentStatus.MANUALLY_RESOLVED, fixture.reload(payment).status());
  }

  @Test
  void resolvingACaseForANonReconciliationPaymentDoesNotTouchThePaymentState() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.createdPayment();
    ReconciliationCase opened =
        fixture.service
            .open(OPS, MERCHANT_ID, payment.id(), ReconciliationReason.MANUAL_REQUEST, "manual-review")
            .orElseThrow();

    fixture.service.applyAction(OPS, opened.id(), ReconciliationCaseStatus.RESOLVED, "no action needed");

    assertEquals(PaymentStatus.CREATED, fixture.reload(payment).status());
  }

  private static final class Fixture {
    private final InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    private final InMemoryOutboxStore outbox = new InMemoryOutboxStore();
    private final InMemoryReconciliationCaseStore cases = new InMemoryReconciliationCaseStore();
    private Instant now = BASE;
    private final ReconciliationService service =
        new ReconciliationService(
            cases,
            payments,
            new DefaultAuthorizationService(),
            new PaymentOutboxRecorder(outbox),
            new MutableClock());

    private PaymentIntent createdPayment() {
      PaymentIntent payment =
          PaymentIntent.create(
              new PaymentId(UUID.randomUUID()),
              MERCHANT_ID,
              new IdempotencyKey("reconciliation-key-" + UUID.randomUUID()),
              RequestHash.sha256OfCanonicalUtf8("reconciliation-test"),
              new ChainId(31_337),
              new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
              new AtomicAmount("12500000"),
              EvmAddress.parse("0x2222222222222222222222222222222222222222"),
              advance(),
              ActorType.SERVICE_ACCOUNT);
      payments.save(payment);
      return payment;
    }

    private PaymentIntent expiredPayment() {
      PaymentIntent payment = createdPayment();
      payment.transitionTo(PaymentStatus.SUBMISSION_REQUESTED, ActorType.SERVICE_ACCOUNT, advance());
      payment.transitionTo(PaymentStatus.SUBMITTED, ActorType.SERVICE_ACCOUNT, advance());
      payment.transitionTo(PaymentStatus.EXPIRED, ActorType.SERVICE_ACCOUNT, advance());
      payments.save(payment);
      return payment;
    }

    private PaymentIntent reload(PaymentIntent payment) {
      return payments
          .findByMerchantIdAndId(payment.merchantId().value(), payment.id().value())
          .orElseThrow();
    }

    private Instant advance() {
      now = now.plusSeconds(5);
      return now;
    }

    private final class MutableClock extends Clock {
      @Override
      public java.time.ZoneId getZone() {
        return ZoneOffset.UTC;
      }

      @Override
      public Clock withZone(java.time.ZoneId zone) {
        return this;
      }

      @Override
      public Instant instant() {
        return now;
      }
    }
  }
}
