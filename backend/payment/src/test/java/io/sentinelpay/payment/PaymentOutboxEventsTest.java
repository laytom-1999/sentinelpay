package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.ChainSubmission;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.BlockHeaderSource;
import io.sentinelpay.chain.indexer.CanonicalBlockTracker;
import io.sentinelpay.chain.indexer.InMemoryCanonicalBlockStore;
import io.sentinelpay.chain.indexer.InMemoryChainEventStore;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.chain.transaction.InMemoryChainTransactionStore;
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
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.Token;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies that every audited payment state change appends exactly one outbox event, and that
 * idempotent replays never duplicate the published history.
 */
class PaymentOutboxEventsTest {
  private static final Instant NOW = Instant.parse("2026-07-30T00:00:00Z");
  private static final ChainId CHAIN_ID = new ChainId(31_337);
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
  void creationAndSuccessfulSubmissionAppendOneEventPerStateChange() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.create("outbox-lifecycle-key-00001");
    fixture.submit(payment, successfulGateway());

    assertEquals(
        List.of(
            OutboxEventType.PAYMENT_CREATED_V1,
            OutboxEventType.PAYMENT_SUBMISSION_REQUESTED_V1,
            OutboxEventType.PAYMENT_TRANSACTION_SUBMITTED_V1),
        fixture.eventTypes());
  }

  @Test
  void idempotentCreationReplayDoesNotAppendAnotherCreatedEvent() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.create("outbox-replay-key-00001");
    fixture.create("outbox-replay-key-00001");

    assertEquals(payment.id(), fixture.payments
        .findByMerchantIdAndId("demo-merchant", payment.id().value()).orElseThrow().id());
    assertEquals(List.of(OutboxEventType.PAYMENT_CREATED_V1), fixture.eventTypes());
  }

  @Test
  void submissionFailurePublishesAReconciliationRequiredEvent() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.create("outbox-failure-key-00001");
    fixture.submit(payment, failingGateway());

    assertEquals(
        List.of(
            OutboxEventType.PAYMENT_CREATED_V1,
            OutboxEventType.PAYMENT_SUBMISSION_REQUESTED_V1,
            OutboxEventType.PAYMENT_REQUIRES_RECONCILIATION_V1),
        fixture.eventTypes());
  }

  @Test
  void confirmationAndFinalizationPublishDistinctEvents() {
    Fixture fixture = new Fixture();
    PaymentIntent payment = fixture.create("outbox-finality-key-00001");
    fixture.submit(payment, successfulGateway());
    new ReceiptTrackingWorker(
            fixture.payments,
            new DefaultAuthorizationService(),
            fixture.transactions,
            confirmedGateway(),
            3,
            Duration.ofSeconds(30),
            fixture.recorder,
            Clock.fixed(NOW.plusSeconds(5), ZoneOffset.UTC))
        .track(MERCHANT, payment.merchantId(), payment.id());

    assertTrue(fixture.eventTypes().contains(OutboxEventType.PAYMENT_TRANSACTION_CONFIRMED_V1));
    assertTrue(fixture.eventTypes().contains(OutboxEventType.PAYMENT_FINALIZED_V1));
  }

  @Test
  void reorgProjectionPublishesAReorgDetectedEvent() {
    Fixture fixture = new Fixture();
    BlockHeader oldBlock2 = header(2, "2", "1");
    BlockHeader replacementBlock2 = header(2, "a", "1");
    BlockHeader replacementBlock3 = header(3, "b", "a");
    CanonicalBlockTracker tracker =
        new CanonicalBlockTracker(
            new InMemoryCanonicalBlockStore(),
            new InMemoryChainEventStore(),
            new StaticHeaderSource(Map.of(replacementBlock2.hash(), replacementBlock2)));
    tracker.observe(header(0, "0", "f"));
    tracker.observe(header(1, "1", "0"));
    tracker.observe(oldBlock2);

    PaymentIntent payment = fixture.confirmedPayment(oldBlock2);
    ReorgResolution reorg = tracker.observe(replacementBlock3).reorg().orElseThrow();

    new PaymentReorgProjectionService(fixture.payments, fixture.transactions, fixture.recorder,
            Clock.fixed(NOW.plusSeconds(10), ZoneOffset.UTC))
        .project(reorg);

    assertEquals(
        io.sentinelpay.domain.payment.PaymentStatus.REORGED,
        fixture.payments
            .findByMerchantIdAndId(payment.merchantId().value(), payment.id().value())
            .orElseThrow()
            .status());
    assertTrue(fixture.eventTypes().contains(OutboxEventType.REORG_DETECTED_V1));
  }

  private static BlockHeader header(long number, String hashNibble, String parentNibble) {
    return new BlockHeader(CHAIN_ID, BigInteger.valueOf(number), hash(hashNibble), hash(parentNibble));
  }

  private static String hash(String nibble) {
    return "0x" + nibble.repeat(64);
  }

  private final class Fixture {
    private final InMemoryOutboxStore outbox = new InMemoryOutboxStore();
    private final OutboxRecorder recorder = new PaymentOutboxRecorder(outbox);
    private final InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    private final InMemoryChainTransactionStore transactions = new InMemoryChainTransactionStore();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private int idempotencySuffix;

    private PaymentIntent create(String idempotencyKey) {
      return new PaymentApplicationService(payments, new DefaultAuthorizationService(), recorder, clock)
          .create(
              MERCHANT,
              new CreatePaymentCommand(
                  new MerchantId("demo-merchant"),
                  new IdempotencyKey(idempotencyKey),
                  CHAIN_ID,
                  new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
                  new AtomicAmount("12500000"),
                  EvmAddress.parse("0x2222222222222222222222222222222222222222")))
          .payment();
    }

    private void submit(PaymentIntent payment, DeterministicChainGateway gateway) {
      new PaymentSubmissionService(
              payments,
              new DefaultAuthorizationService(),
              transactions,
              gateway,
              ROUTER,
              SIGNER,
              recorder,
              clock)
          .submit(MERCHANT, payment.merchantId(), payment.id());
    }

    private PaymentIntent confirmedPayment(BlockHeader receiptBlock) {
      PaymentIntent payment = create("outbox-reorg-key-" + (++idempotencySuffix));
      payment.transitionTo(
          io.sentinelpay.domain.payment.PaymentStatus.SUBMISSION_REQUESTED,
          ActorType.SERVICE_ACCOUNT,
          NOW.plusSeconds(1));
      payment.transitionTo(
          io.sentinelpay.domain.payment.PaymentStatus.SUBMITTED, ActorType.SERVICE_ACCOUNT, NOW.plusSeconds(2));
      payment.transitionTo(
          io.sentinelpay.domain.payment.PaymentStatus.CONFIRMED, ActorType.SERVICE_ACCOUNT, NOW.plusSeconds(3));
      payments.save(payment);
      ChainTransaction transaction =
          ChainTransaction.submitted(
                  payment, new ChainSubmission(HASH, SIGNER, BigInteger.valueOf(7), NOW.plusSeconds(2)))
              .recordReceipt(new ChainReceipt(HASH, true, receiptBlock.number(), receiptBlock.hash()));
      transactions.recordSubmitted(transaction);
      transactions.save(transaction);
      return payment;
    }

    private List<OutboxEventType> eventTypes() {
      return outbox.snapshot().stream().map(OutboxRecord::eventType).toList();
    }
  }

  private static DeterministicChainGateway successfulGateway() {
    return new DeterministicChainGateway(
        Optional.of(new ChainReceipt(HASH, true, BigInteger.ZERO, BLOCK_HASH)),
        null,
        BigInteger.ZERO,
        NOW);
  }

  private static DeterministicChainGateway confirmedGateway() {
    return new DeterministicChainGateway(
        Optional.of(new ChainReceipt(HASH, true, BigInteger.valueOf(100), BLOCK_HASH)),
        null,
        BigInteger.valueOf(102),
        NOW);
  }

  private static DeterministicChainGateway failingGateway() {
    return new DeterministicChainGateway(
        Optional.empty(),
        new ChainGatewayException("RPC_TIMEOUT", "RPC call timed out"),
        BigInteger.ZERO,
        NOW);
  }

  private static final class StaticHeaderSource implements BlockHeaderSource {
    private final Map<String, BlockHeader> headersByHash;

    private StaticHeaderSource(Map<String, BlockHeader> headersByHash) {
      this.headersByHash = headersByHash;
    }

    @Override
    public BlockHeader byNumber(ChainId chainId, BigInteger blockNumber) {
      throw new UnsupportedOperationException("This test resolves headers by hash only");
    }

    @Override
    public Optional<BlockHeader> byHash(ChainId chainId, String blockHash) {
      return Optional.ofNullable(headersByHash.get(blockHash));
    }
  }
}
