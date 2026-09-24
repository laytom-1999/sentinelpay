package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.ChainSubmission;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Objects;

/** Immutable evidence for the latest controlled transaction associated with a payment. */
public record ChainTransaction(
    PaymentId paymentId,
    MerchantId merchantId,
    ChainId chainId,
    TransactionHash transactionHash,
    EvmAddress signerAddress,
    BigInteger nonce,
    ChainTransactionStatus status,
    Instant submittedAt,
    BigInteger blockNumber,
    String blockHash,
    String failureCode) {
  public ChainTransaction {
    Objects.requireNonNull(paymentId, "Payment ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(nonce, "Transaction nonce must not be null");
    Objects.requireNonNull(status, "Transaction status must not be null");
    Objects.requireNonNull(submittedAt, "Submission time must not be null");
  }

  public static ChainTransaction submitted(PaymentIntent payment, ChainSubmission submission) {
    Objects.requireNonNull(payment, "Payment intent must not be null");
    Objects.requireNonNull(submission, "Chain submission must not be null");
    return new ChainTransaction(
        payment.id(),
        payment.merchantId(),
        payment.chainId(),
        submission.transactionHash(),
        submission.signerAddress(),
        submission.nonce(),
        ChainTransactionStatus.SUBMITTED,
        submission.submittedAt(),
        null,
        null,
        null);
  }

  public ChainTransaction recordReceipt(ChainReceipt receipt) {
    if (!transactionHash.equals(receipt.transactionHash())) {
      throw new IllegalArgumentException("Receipt transaction hash does not match stored transaction");
    }
    return new ChainTransaction(
        paymentId,
        merchantId,
        chainId,
        transactionHash,
        signerAddress,
        nonce,
        receipt.successful() ? ChainTransactionStatus.CONFIRMED : ChainTransactionStatus.REVERTED,
        submittedAt,
        receipt.blockNumber(),
        receipt.blockHash(),
        receipt.successful() ? null : "REVERTED");
  }

  public ChainTransaction expire(String failureCode) {
    return new ChainTransaction(
        paymentId,
        merchantId,
        chainId,
        transactionHash,
        signerAddress,
        nonce,
        ChainTransactionStatus.EXPIRED,
        submittedAt,
        blockNumber,
        blockHash,
        Objects.requireNonNull(failureCode, "Failure code must not be null"));
  }

  public ChainTransaction reorg(String evidenceReference) {
    if (blockNumber == null || blockHash == null) {
      throw new IllegalStateException("A transaction without receipt block evidence cannot be reorged");
    }
    return new ChainTransaction(
        paymentId,
        merchantId,
        chainId,
        transactionHash,
        signerAddress,
        nonce,
        ChainTransactionStatus.REORGED,
        submittedAt,
        blockNumber,
        blockHash,
        Objects.requireNonNull(evidenceReference, "Reorg evidence must not be null"));
  }
}
