package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.InMemoryChainTransactionStore;
import io.sentinelpay.chain.transaction.InMemoryTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionOperationType;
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
import org.web3j.crypto.Hash;

class PaymentSubmissionServiceTest {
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
  private static final Instant NOW = Instant.parse("2026-07-30T00:00:00Z");

  @Test
  void recordsTheSubmittedTransactionOnlyAfterTheGatewayReturnsAHash() {
    DeterministicChainGateway gateway = successfulGateway();
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    ChainTransactionStore transactions = new InMemoryChainTransactionStore();
    PaymentIntent payment = createPayment(payments);
    PaymentSubmissionService service = newSubmissionService(payments, transactions, gateway);

    PaymentIntent submitted = service.submit(MERCHANT, payment.merchantId(), payment.id()).orElseThrow();

    assertEquals(PaymentStatus.SUBMITTED, submitted.status());
    assertTrue(transactions.findByPaymentId(payment.id()).isPresent());
    assertEquals(2, gateway.preparedCalls().size());
    assertEquals("0x095ea7b3", gateway.preparedCalls().getFirst().calldata().substring(0, 10));
    assertTrue(
        gateway.preparedCalls().get(1).calldata().contains(
            Hash.sha3String(payment.paymentReference()).substring(2)));
    assertEquals(BigInteger.valueOf(7), gateway.broadcasts().getFirst().prepared().nonce());
    assertEquals(BigInteger.valueOf(8), gateway.broadcasts().get(1).prepared().nonce());
  }

  @Test
  void submissionFailureDoesNotMarkThePaymentAsSubmittedOrCreateATransaction() {
    DeterministicChainGateway gateway =
        new DeterministicChainGateway(
            Optional.empty(),
            new ChainGatewayException("RPC_TIMEOUT", "RPC call timed out"),
            BigInteger.ZERO,
            NOW);
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    ChainTransactionStore transactions = new InMemoryChainTransactionStore();
    PaymentIntent payment = createPayment(payments);
    PaymentSubmissionService service = newSubmissionService(payments, transactions, gateway);

    PaymentIntent failed = service.submit(MERCHANT, payment.merchantId(), payment.id()).orElseThrow();

    assertEquals(PaymentStatus.SUBMISSION_FAILED, failed.status());
    assertFalse(transactions.findByPaymentId(payment.id()).isPresent());
  }

  @Test
  void unknownBroadcastKeepsEvidenceAndReceiptRecoveryDoesNotCreateAnotherApprovalAttempt() {
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    ChainTransactionStore transactions = new InMemoryChainTransactionStore();
    InMemoryTransactionRuntimeStore runtime = new InMemoryTransactionRuntimeStore();
    PaymentIntent payment = createPayment(payments);
    DeterministicChainGateway gateway =
        new DeterministicChainGateway(
            Optional.of(
                new ChainReceipt(
                    new TransactionHash(
                        "0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
                    true,
                    BigInteger.ONE,
                    "0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")),
            Optional.empty(),
            null,
            BigInteger.ONE,
            NOW,
            true);
    PaymentSubmissionService service =
        new PaymentSubmissionService(
            payments,
            new DefaultAuthorizationService(),
            transactions,
            runtime,
            gateway,
            ROUTER,
            SIGNER,
            OutboxRecorder.noop(),
            TransactionRunner.direct(),
            io.sentinelpay.chain.gateway.TransactionFeePolicy
                .conservativeLocalTestnetDefaults(),
            Duration.ofSeconds(1),
            Clock.fixed(NOW, ZoneOffset.UTC));

    PaymentIntent unknown =
        service.submit(MERCHANT, payment.merchantId(), payment.id()).orElseThrow();
    assertEquals(PaymentStatus.BROADCAST_UNKNOWN, unknown.status());
    assertFalse(transactions.findByPaymentId(payment.id()).isPresent());

    PaymentIntent recovered =
        service.submit(MERCHANT, payment.merchantId(), payment.id()).orElseThrow();

    assertEquals(PaymentStatus.SUBMITTED, recovered.status());
    assertEquals(2, gateway.broadcasts().size());
    assertEquals(2, gateway.preparedCalls().size());
    assertEquals(2, runtime.findOperations("PAYMENT", payment.id().value()).size());
    assertEquals(
        1,
        runtime
            .findOperation(
                "PAYMENT", payment.id().value(), TransactionOperationType.ERC20_APPROVAL)
            .map(operation -> runtime.findAttempts(operation.id()).size())
            .orElseThrow());
  }

  private static PaymentSubmissionService newSubmissionService(
      PaymentIntentRepository payments,
      ChainTransactionStore transactions,
      DeterministicChainGateway gateway) {
    return new PaymentSubmissionService(
        payments,
        new DefaultAuthorizationService(),
        transactions,
        gateway,
        ROUTER,
        SIGNER,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static PaymentIntent createPayment(PaymentIntentRepository payments) {
    PaymentApplicationService creation =
        new PaymentApplicationService(
            payments, new DefaultAuthorizationService(), Clock.fixed(NOW, ZoneOffset.UTC));
    return creation
        .create(
            MERCHANT,
            new CreatePaymentCommand(
                new MerchantId("demo-merchant"),
                new IdempotencyKey("payment-submission-key-00001"),
                new ChainId(31_337),
                new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
                new AtomicAmount("12500000"),
                EvmAddress.parse("0x2222222222222222222222222222222222222222")))
        .payment();
  }

  private static DeterministicChainGateway successfulGateway() {
    return new DeterministicChainGateway(
        Optional.of(
            new ChainReceipt(
                new TransactionHash(
                    "0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
                true,
                BigInteger.ONE,
                "0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb")),
        null,
        BigInteger.ONE,
        NOW);
  }
}
