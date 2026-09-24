package io.sentinelpay.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.ChainSubmission;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.BlockHeaderSource;
import io.sentinelpay.chain.indexer.BlockObservation;
import io.sentinelpay.chain.indexer.CanonicalBlockTracker;
import io.sentinelpay.chain.indexer.InMemoryCanonicalBlockStore;
import io.sentinelpay.chain.indexer.InMemoryChainEventStore;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.chain.transaction.ChainTransactionStatus;
import io.sentinelpay.chain.transaction.InMemoryChainTransactionStore;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.event.PaymentTimelineEventType;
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
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PaymentReorgProjectionServiceTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final Instant CREATED_AT = Instant.parse("2026-07-30T00:00:00Z");
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
  private static final TransactionHash TRANSACTION_HASH = new TransactionHash(hash("d"));

  @Test
  void parentHashBreakRewindsTheCursorAndProjectsAReorgTimelineForAffectedPayments() {
    BlockHeader block0 = header(0, "0", "f");
    BlockHeader block1 = header(1, "1", "0");
    BlockHeader oldBlock2 = header(2, "2", "1");
    BlockHeader replacementBlock2 = header(2, "a", "1");
    BlockHeader replacementBlock3 = header(3, "b", "a");
    CanonicalBlockTracker tracker =
        new CanonicalBlockTracker(
            new InMemoryCanonicalBlockStore(),
            new InMemoryChainEventStore(),
            new FakeHeaderSource(Map.of(replacementBlock2.hash(), replacementBlock2)));
    tracker.observe(block0);
    tracker.observe(block1);
    tracker.observe(oldBlock2);

    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    InMemoryChainTransactionStore transactions = new InMemoryChainTransactionStore();
    PaymentIntent payment = confirmedPayment(payments, transactions, oldBlock2);

    BlockObservation observation = tracker.observe(replacementBlock3);
    ReorgResolution reorg = observation.reorg().orElseThrow();
    int affected =
        new PaymentReorgProjectionService(
                payments,
                transactions,
                Clock.fixed(CREATED_AT.plusSeconds(10), ZoneOffset.UTC))
            .project(reorg);

    PaymentIntent reorged =
        payments.findByMerchantIdAndId(payment.merchantId().value(), payment.id().value()).orElseThrow();
    assertEquals(BigInteger.valueOf(2), reorg.rescanFromBlock());
    assertEquals(1, affected);
    assertEquals(PaymentStatus.REORGED, reorged.status());
    assertEquals(
        ChainTransactionStatus.REORGED,
        transactions.findByPaymentId(reorged.id()).orElseThrow().status());
    assertTrue(
        reorged.timeline().stream()
            .anyMatch(entry -> entry.type() == PaymentTimelineEventType.REORG_DETECTED));
  }

  private static PaymentIntent confirmedPayment(
      InMemoryPaymentIntentRepository payments,
      InMemoryChainTransactionStore transactions,
      BlockHeader receiptBlock) {
    PaymentIntent payment =
        new PaymentApplicationService(
                payments,
                new DefaultAuthorizationService(),
                Clock.fixed(CREATED_AT, ZoneOffset.UTC))
            .create(
                MERCHANT,
                new CreatePaymentCommand(
                    new MerchantId("demo-merchant"),
                    new IdempotencyKey("payment-reorg-projection-key-01"),
                    CHAIN_ID,
                    new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
                    new AtomicAmount("12500000"),
                    EvmAddress.parse("0x2222222222222222222222222222222222222222")))
            .payment();
    payment.transitionTo(PaymentStatus.SUBMISSION_REQUESTED, ActorType.SERVICE_ACCOUNT, CREATED_AT.plusSeconds(1));
    payment.transitionTo(PaymentStatus.SUBMITTED, ActorType.SERVICE_ACCOUNT, CREATED_AT.plusSeconds(2));
    payment.transitionTo(PaymentStatus.CONFIRMED, ActorType.SERVICE_ACCOUNT, CREATED_AT.plusSeconds(3));
    payments.save(payment);
    ChainTransaction transaction =
        ChainTransaction.submitted(
                payment,
                new ChainSubmission(TRANSACTION_HASH, SIGNER, BigInteger.valueOf(7), CREATED_AT.plusSeconds(2)))
            .recordReceipt(
                new ChainReceipt(
                    TRANSACTION_HASH, true, receiptBlock.number(), receiptBlock.hash()));
    transactions.recordSubmitted(transaction);
    transactions.save(transaction);
    return payment;
  }

  private static BlockHeader header(long number, String hashNibble, String parentNibble) {
    return new BlockHeader(CHAIN_ID, BigInteger.valueOf(number), hash(hashNibble), hash(parentNibble));
  }

  private static String hash(String nibble) {
    return "0x" + nibble.repeat(64);
  }

  private static final class FakeHeaderSource implements BlockHeaderSource {
    private final Map<String, BlockHeader> headersByHash;

    private FakeHeaderSource(Map<String, BlockHeader> headersByHash) {
      this.headersByHash = headersByHash;
    }

    @Override
    public BlockHeader byNumber(ChainId chainId, BigInteger blockNumber) {
      throw new UnsupportedOperationException("This test only resolves reorg ancestors by hash");
    }

    @Override
    public Optional<BlockHeader> byHash(ChainId chainId, String blockHash) {
      return Optional.ofNullable(headersByHash.get(blockHash));
    }
  }
}
