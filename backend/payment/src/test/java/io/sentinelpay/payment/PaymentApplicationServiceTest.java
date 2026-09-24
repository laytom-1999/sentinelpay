package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.domain.access.AccessDeniedException;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.Token;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

class PaymentApplicationServiceTest {
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Test
  void replaysTheOriginalPaymentForTheSameMerchantKeyAndCanonicalRequest() {
    PaymentApplicationService service = newService();

    PaymentCreationResult first = service.create(MERCHANT, command("12500000"));
    PaymentCreationResult replay = service.create(MERCHANT, command("12500000"));

    assertTrue(first.created());
    assertFalse(replay.created());
    assertEquals(first.payment().id(), replay.payment().id());
  }

  @Test
  void rejectsAKeyReusedForADifferentCanonicalRequest() {
    PaymentApplicationService service = newService();
    service.create(MERCHANT, command("12500000"));

    assertThrows(IdempotencyKeyReusedException.class, () -> service.create(MERCHANT, command("12500001")));
  }

  @Test
  void concurrentIdenticalRequestsCreateExactlyOnePayment() throws Exception {
    PaymentApplicationService service = newService();
    Callable<PaymentCreationResult> create = () -> service.create(MERCHANT, command("12500000"));

    try (var executor = Executors.newFixedThreadPool(2)) {
      List<PaymentCreationResult> results = executor.invokeAll(List.of(create, create)).stream()
          .map(future -> {
            try {
              return future.get();
            } catch (Exception exception) {
              throw new AssertionError(exception);
            }
          })
          .toList();

      assertEquals(1, results.stream().map(result -> result.payment().id()).distinct().count());
      assertEquals(1, results.stream().filter(PaymentCreationResult::created).count());
    }
  }

  @Test
  void rejectsAPaymentCreationOutsideTheAuthenticatedMerchantScope() {
    PaymentApplicationService service = newService();
    CreatePaymentCommand otherMerchant =
        new CreatePaymentCommand(
            new MerchantId("another-merchant"),
            command("12500000").idempotencyKey(),
            command("12500000").chainId(),
            command("12500000").token(),
            command("12500000").amount(),
            command("12500000").recipient());

    assertThrows(AccessDeniedException.class, () -> service.create(MERCHANT, otherMerchant));
  }

  private static PaymentApplicationService newService() {
    return new PaymentApplicationService(
        new InMemoryPaymentIntentRepository(),
        new DefaultAuthorizationService(),
        Clock.fixed(Instant.parse("2026-07-30T00:00:00Z"), ZoneOffset.UTC));
  }

  private static CreatePaymentCommand command(String amountAtomic) {
    return new CreatePaymentCommand(
        new MerchantId("demo-merchant"),
        new io.sentinelpay.domain.model.IdempotencyKey("payment-create-key-00001"),
        new ChainId(31337),
        new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount(amountAtomic),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"));
  }
}
