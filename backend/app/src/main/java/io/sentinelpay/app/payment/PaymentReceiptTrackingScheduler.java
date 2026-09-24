package io.sentinelpay.app.payment;

import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.ReceiptTrackingWorker;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Polls submitted payments with a narrowly scoped internal service identity. */
final class PaymentReceiptTrackingScheduler {
  private static final Logger LOG = LoggerFactory.getLogger(PaymentReceiptTrackingScheduler.class);

  private final PaymentIntentRepository payments;
  private final ReceiptTrackingWorker tracker;
  private final OperationalObservation observations;

  PaymentReceiptTrackingScheduler(
      PaymentIntentRepository payments,
      ReceiptTrackingWorker tracker,
      OperationalObservation observations) {
    this.payments = Objects.requireNonNull(payments, "Payment repository must not be null");
    this.tracker = Objects.requireNonNull(tracker, "Receipt tracker must not be null");
    this.observations = Objects.requireNonNull(observations, "Observations must not be null");
  }

  @Scheduled(fixedDelayString = "${sentinelpay.receipt-tracking.poll-delay-ms:1000}")
  void pollSubmittedPayments() {
    observations.observe(
        "sentinelpay.payment.receipt",
        "poll",
        () ->
            payments.listAllForOperationalMetrics().stream()
                .filter(payment -> payment.status() == PaymentStatus.SUBMITTED)
                .forEach(this::track));
  }

  private void track(PaymentIntent payment) {
    try {
      tracker.track(actorFor(payment), payment.merchantId(), payment.id());
    } catch (RuntimeException exception) {
      LOG.warn("Receipt tracking failed paymentId={}", payment.id().value(), exception);
    }
  }

  private static ActorPrincipal actorFor(PaymentIntent payment) {
    String merchantId = payment.merchantId().value();
    return new ActorPrincipal(
        "receipt-tracker",
        ActorType.SERVICE_ACCOUNT,
        Set.of(ActorRole.MERCHANT_API),
        Set.of(merchantId),
        AuthenticationMethod.FUTURE_SERVICE_CREDENTIAL);
  }
}
