package io.sentinelpay.app.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.micrometer.observation.ObservationRegistry;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.payment.PaymentIntentRepository;
import io.sentinelpay.payment.ReceiptTrackingWorker;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PaymentReceiptTrackingSchedulerTest {
  @Test
  void pollsOnlySubmittedPaymentsWithAMerchantScopedServiceIdentity() {
    PaymentIntentRepository payments = mock(PaymentIntentRepository.class);
    ReceiptTrackingWorker tracker = mock(ReceiptTrackingWorker.class);
    PaymentIntent submitted = mock(PaymentIntent.class);
    PaymentIntent created = mock(PaymentIntent.class);
    MerchantId merchantId = new MerchantId("demo-merchant");
    PaymentId paymentId = new PaymentId(UUID.randomUUID());
    when(submitted.status()).thenReturn(PaymentStatus.SUBMITTED);
    when(submitted.merchantId()).thenReturn(merchantId);
    when(submitted.id()).thenReturn(paymentId);
    when(created.status()).thenReturn(PaymentStatus.CREATED);
    when(payments.listAllForOperationalMetrics()).thenReturn(List.of(submitted, created));
    PaymentReceiptTrackingScheduler scheduler =
        new PaymentReceiptTrackingScheduler(
            payments,
            tracker,
            new OperationalObservation(ObservationRegistry.NOOP));

    scheduler.pollSubmittedPayments();

    ArgumentCaptor<ActorPrincipal> actor = ArgumentCaptor.forClass(ActorPrincipal.class);
    verify(tracker).track(actor.capture(), org.mockito.ArgumentMatchers.eq(merchantId),
        org.mockito.ArgumentMatchers.eq(paymentId));
    assertThat(actor.getValue().roles()).containsExactly(ActorRole.MERCHANT_API);
    assertThat(actor.getValue().merchantScopes()).containsExactly("demo-merchant");
    verifyNoMoreInteractions(tracker);
  }
}
