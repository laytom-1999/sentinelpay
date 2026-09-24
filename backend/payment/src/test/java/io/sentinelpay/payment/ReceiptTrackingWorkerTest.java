package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.transaction.ChainTransactionStatus;
import io.sentinelpay.chain.transaction.InMemoryChainTransactionStore;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.domain.payment.Token;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReceiptTrackingWorkerTest {
  private static final Instant SUBMITTED_AT = Instant.parse("2026-07-30T00:00:00Z");
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final EvmAddress ROUTER =
      EvmAddress.parse("0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
  private static final TransactionHash HASH =
      new TransactionHash("0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
  private static final String BLOCK_HASH =
      "0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

  @Test
  void confirmsAndFinalizesOnlyAfterTheConfiguredConfirmationCount() {
    DeterministicChainGateway gateway = gateway(
        Optional.of(new ChainReceipt(HASH, true, BigInteger.valueOf(100), BLOCK_HASH)),
        BigInteger.valueOf(102));
    Fixture fixture = submittedFixture(gateway);

    PaymentIntent payment = fixture.worker.track(MERCHANT, fixture.payment.merchantId(), fixture.payment.id()).orElseThrow();

    assertEquals(PaymentStatus.FINALIZED, payment.status());
    assertEquals(
        ChainTransactionStatus.CONFIRMED,
        fixture.transactions.findByPaymentId(payment.id()).orElseThrow().status());
  }

  @Test
  void confirmsButDoesNotFinalizeBeforeTheConfiguredConfirmationCount() {
    DeterministicChainGateway gateway =
        gateway(
            Optional.of(new ChainReceipt(HASH, true, BigInteger.valueOf(100), BLOCK_HASH)),
            BigInteger.valueOf(101));
    Fixture fixture = submittedFixture(gateway);

    PaymentIntent payment =
        fixture.worker.track(MERCHANT, fixture.payment.merchantId(), fixture.payment.id()).orElseThrow();

    assertEquals(PaymentStatus.CONFIRMED, payment.status());
  }

  @Test
  void revertedReceiptNeverFinalizesThePayment() {
    DeterministicChainGateway gateway = gateway(
        Optional.of(new ChainReceipt(HASH, false, BigInteger.valueOf(100), BLOCK_HASH)),
        BigInteger.valueOf(102));
    Fixture fixture = submittedFixture(gateway);

    PaymentIntent payment = fixture.worker.track(MERCHANT, fixture.payment.merchantId(), fixture.payment.id()).orElseThrow();

    assertEquals(PaymentStatus.EXPIRED, payment.status());
    assertEquals(
        ChainTransactionStatus.REVERTED,
        fixture.transactions.findByPaymentId(payment.id()).orElseThrow().status());
  }

  @Test
  void missingReceiptExpiresAfterTheConfiguredTimeout() {
    DeterministicChainGateway gateway = gateway(Optional.empty(), BigInteger.valueOf(102));
    Fixture fixture = submittedFixture(gateway);

    PaymentIntent payment = fixture.worker.track(MERCHANT, fixture.payment.merchantId(), fixture.payment.id()).orElseThrow();

    assertEquals(PaymentStatus.EXPIRED, payment.status());
    assertEquals(
        ChainTransactionStatus.EXPIRED,
        fixture.transactions.findByPaymentId(payment.id()).orElseThrow().status());
  }

  private static Fixture submittedFixture(DeterministicChainGateway gateway) {
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    InMemoryChainTransactionStore transactions = new InMemoryChainTransactionStore();
    PaymentIntent payment =
        new PaymentApplicationService(
                payments,
                new DefaultAuthorizationService(),
                Clock.fixed(SUBMITTED_AT, ZoneOffset.UTC))
            .create(
                MERCHANT,
                new CreatePaymentCommand(
                    new MerchantId("demo-merchant"),
                    new IdempotencyKey("receipt-tracking-key-00001"),
                    new ChainId(31_337),
                    new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
                    new AtomicAmount("12500000"),
                    EvmAddress.parse("0x2222222222222222222222222222222222222222")))
            .payment();
    new PaymentSubmissionService(
            payments,
            new DefaultAuthorizationService(),
            transactions,
            gateway,
            ROUTER,
            SIGNER,
            Clock.fixed(SUBMITTED_AT, ZoneOffset.UTC))
        .submit(MERCHANT, payment.merchantId(), payment.id());
    ReceiptTrackingWorker worker =
        new ReceiptTrackingWorker(
            payments,
            new DefaultAuthorizationService(),
            transactions,
            gateway,
            3,
            Duration.ofSeconds(30),
            Clock.fixed(SUBMITTED_AT.plusSeconds(31), ZoneOffset.UTC));
    return new Fixture(payment, transactions, worker);
  }

  private record Fixture(
      PaymentIntent payment, InMemoryChainTransactionStore transactions, ReceiptTrackingWorker worker) {}

  private static DeterministicChainGateway gateway(
      Optional<ChainReceipt> receipt, BigInteger latestBlock) {
    return new DeterministicChainGateway(
        Optional.of(new ChainReceipt(HASH, true, BigInteger.ONE, BLOCK_HASH)),
        receipt,
        null,
        latestBlock,
        SUBMITTED_AT);
  }
}
