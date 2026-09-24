package io.sentinelpay.reconciliation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.ChainSubmission;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.domain.access.ActorType;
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
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Every rule names exactly one reason and never fires for healthy payments. */
class ReconciliationRulesTest {
  private static final Instant BASE = Instant.parse("2026-07-30T00:00:00Z");
  private static final MerchantId MERCHANT_ID = new MerchantId("demo-merchant");
  private static final EvmAddress RECIPIENT =
      EvmAddress.parse("0x2222222222222222222222222222222222222222");
  private static final TransactionHash HASH =
      new TransactionHash("0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0xbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");

  @Test
  void aHealthyConfirmedPaymentRequiresNoCase() {
    PaymentIntent payment = paymentInStatus(PaymentStatus.CONFIRMED);

    assertTrue(ReconciliationRules.evaluate(payment, Optional.empty(), Optional.empty()).isEmpty());
  }

  @Test
  void aSubmissionFailedPaymentNamesTheSubmissionFailure() {
    PaymentIntent payment = paymentInStatus(PaymentStatus.SUBMISSION_FAILED);

    assertEquals(
        Optional.of(ReconciliationReason.SUBMISSION_FAILED),
        ReconciliationRules.evaluate(payment, Optional.empty(), Optional.empty()));
  }

  @Test
  void anExpiredPaymentWithoutReceiptEvidenceIsAReceiptTimeout() {
    PaymentIntent payment = paymentInStatus(PaymentStatus.EXPIRED);
    ChainTransaction transaction = submittedTransaction(payment).expire("RECEIPT_TIMEOUT");

    assertEquals(
        Optional.of(ReconciliationReason.RECEIPT_TIMEOUT),
        ReconciliationRules.evaluate(payment, Optional.of(transaction), Optional.empty()));
  }

  @Test
  void anExpiredPaymentWithARevertedReceiptIsAReceiptRevert() {
    PaymentIntent payment = paymentInStatus(PaymentStatus.EXPIRED);
    ChainTransaction transaction =
        submittedTransaction(payment)
            .recordReceipt(new ChainReceipt(HASH, false, BigInteger.valueOf(100), blockHash("b")));

    assertEquals(
        Optional.of(ReconciliationReason.RECEIPT_REVERT),
        ReconciliationRules.evaluate(payment, Optional.of(transaction), Optional.empty()));
  }

  @Test
  void aReorgedPaymentWithoutReplacementIsFlagged() {
    PaymentIntent payment = paymentInStatus(PaymentStatus.REORGED);

    assertEquals(
        Optional.of(ReconciliationReason.REORG_NO_REPLACEMENT),
        ReconciliationRules.evaluate(payment, Optional.empty(), Optional.empty()));
  }

  @Test
  void onChainAmountOrRecipientMismatchWinsOverEveryOtherRule() {
    PaymentIntent payment = paymentInStatus(PaymentStatus.CONFIRMED);
    ChainTransferEvidence mismatchedAmount =
        new ChainTransferEvidence(HASH.value(), new AtomicAmount("99"), RECIPIENT);

    assertEquals(
        Optional.of(ReconciliationReason.AMOUNT_OR_RECIPIENT_MISMATCH),
        ReconciliationRules.evaluate(payment, Optional.empty(), Optional.of(mismatchedAmount)));

    ChainTransferEvidence mismatchedRecipient =
        new ChainTransferEvidence(
            HASH.value(),
            payment.amount(),
            EvmAddress.parse("0x3333333333333333333333333333333333333333"));
    assertEquals(
        Optional.of(ReconciliationReason.AMOUNT_OR_RECIPIENT_MISMATCH),
        ReconciliationRules.evaluate(payment, Optional.empty(), Optional.of(mismatchedRecipient)));

    ChainTransferEvidence matching = new ChainTransferEvidence(HASH.value(), payment.amount(), RECIPIENT);
    assertTrue(ReconciliationRules.evaluate(payment, Optional.empty(), Optional.of(matching)).isEmpty());
  }

  @Test
  void suspectsKeepsOnlyCandidatesThatRequireACase() {
    PaymentIntent healthy = paymentInStatus(PaymentStatus.CONFIRMED);
    PaymentIntent failed = paymentInStatus(PaymentStatus.SUBMISSION_FAILED);

    List<ReconciliationRules.Candidate> suspects =
        ReconciliationRules.suspects(
            List.of(
                new ReconciliationRules.Candidate(healthy, Optional.empty(), Optional.empty()),
                new ReconciliationRules.Candidate(failed, Optional.empty(), Optional.empty())));

    assertEquals(1, suspects.size());
    assertEquals(failed.id(), suspects.getFirst().payment().id());
  }

  @Test
  void caseLifecycleRejectsImpossibleMoves() {
    ReconciliationCase opened =
        ReconciliationCase.open(
            UUID.randomUUID(),
            new PaymentId(UUID.randomUUID()),
            MERCHANT_ID,
            ReconciliationReason.MANUAL_REQUEST,
            "manual-review",
            "ops-operator",
            BASE);

    assertThrows(
        InvalidReconciliationTransitionException.class, () -> opened.apply(ReconciliationCaseStatus.OPEN, BASE));
    ReconciliationCase resolved = opened.apply(ReconciliationCaseStatus.RESOLVED, BASE.plusSeconds(1));
    assertThrows(
        InvalidReconciliationTransitionException.class,
        () -> resolved.apply(ReconciliationCaseStatus.ACKNOWLEDGED, BASE.plusSeconds(2)));
    assertThrows(
        IllegalArgumentException.class, () -> opened.apply(ReconciliationCaseStatus.RESOLVED, BASE.minusSeconds(1)));
  }

  private static PaymentIntent paymentInStatus(PaymentStatus status) {
    PaymentIntent payment =
        PaymentIntent.create(
            new PaymentId(UUID.randomUUID()),
            MERCHANT_ID,
            new IdempotencyKey("reconciliation-rules-key-" + UUID.randomUUID()),
            RequestHash.sha256OfCanonicalUtf8("reconciliation-rules"),
            new ChainId(31_337),
            new Token(EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
            new AtomicAmount("12500000"),
            RECIPIENT,
            BASE,
            ActorType.SERVICE_ACCOUNT);
    if (status != PaymentStatus.CREATED) {
      payment.transitionTo(PaymentStatus.SUBMISSION_REQUESTED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(1));
    }
    if (status == PaymentStatus.SUBMITTED
        || status == PaymentStatus.CONFIRMED
        || status == PaymentStatus.EXPIRED
        || status == PaymentStatus.REORGED) {
      payment.transitionTo(PaymentStatus.SUBMITTED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(2));
    }
    if (status == PaymentStatus.CONFIRMED || status == PaymentStatus.REORGED) {
      payment.transitionTo(PaymentStatus.CONFIRMED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(3));
    }
    switch (status) {
      case SUBMISSION_FAILED ->
          payment.transitionTo(PaymentStatus.SUBMISSION_FAILED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(2));
      case EXPIRED -> payment.transitionTo(PaymentStatus.EXPIRED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(4));
      case REORGED -> payment.transitionTo(PaymentStatus.REORGED, ActorType.SERVICE_ACCOUNT, BASE.plusSeconds(4));
      default -> {}
    }
    return payment;
  }

  private static ChainTransaction submittedTransaction(PaymentIntent payment) {
    return ChainTransaction.submitted(
        payment, new ChainSubmission(HASH, SIGNER, BigInteger.valueOf(7), BASE.plusSeconds(2)));
  }

  private static String blockHash(String nibble) {
    return "0x" + nibble.repeat(64);
  }
}
