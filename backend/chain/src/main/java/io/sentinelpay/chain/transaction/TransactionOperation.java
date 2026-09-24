package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.web3j.crypto.Hash;

/** Stable business operation whose immutable call intent can have multiple replacement attempts. */
public record TransactionOperation(
    UUID id,
    String aggregateType,
    UUID aggregateId,
    MerchantId merchantId,
    TransactionOperationType type,
    ChainId chainId,
    EvmAddress signerAddress,
    EvmAddress targetAddress,
    BigInteger valueWei,
    String calldata,
    String intentHash,
    TransactionOperationStatus status,
    Instant createdAt,
    Instant updatedAt) {
  public TransactionOperation {
    Objects.requireNonNull(id, "Operation ID must not be null");
    Objects.requireNonNull(aggregateType, "Aggregate type must not be null");
    Objects.requireNonNull(aggregateId, "Aggregate ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(type, "Operation type must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(signerAddress, "Signer address must not be null");
    Objects.requireNonNull(targetAddress, "Target address must not be null");
    Objects.requireNonNull(valueWei, "Value must not be null");
    Objects.requireNonNull(calldata, "Calldata must not be null");
    Objects.requireNonNull(intentHash, "Intent hash must not be null");
    Objects.requireNonNull(status, "Operation status must not be null");
    Objects.requireNonNull(createdAt, "Creation time must not be null");
    Objects.requireNonNull(updatedAt, "Update time must not be null");
    if (aggregateType.isBlank() || valueWei.signum() < 0 || updatedAt.isBefore(createdAt)) {
      throw new IllegalArgumentException("Operation value or timestamps are invalid");
    }
    calldata = calldata.toLowerCase(Locale.ROOT);
  }

  public static TransactionOperation create(
      String aggregateType,
      UUID aggregateId,
      MerchantId merchantId,
      TransactionOperationType type,
      TransactionCall call,
      Instant now) {
    return createWithId(
        UUID.randomUUID(), aggregateType, aggregateId, merchantId, type, call, now);
  }

  public static TransactionOperation createWithId(
      UUID operationId,
      String aggregateType,
      UUID aggregateId,
      MerchantId merchantId,
      TransactionOperationType type,
      TransactionCall call,
      Instant now) {
    Objects.requireNonNull(operationId, "Operation ID must not be null");
    String canonical =
        aggregateType
            + "|"
            + aggregateId
            + "|"
            + type
            + "|"
            + call.chainId().value()
            + "|"
            + call.signerAddress().canonical()
            + "|"
            + call.targetAddress().canonical()
            + "|"
            + call.valueWei()
            + "|"
            + call.calldata().toLowerCase(Locale.ROOT);
    return new TransactionOperation(
        operationId,
        aggregateType,
        aggregateId,
        merchantId,
        type,
        call.chainId(),
        call.signerAddress(),
        call.targetAddress(),
        call.valueWei(),
        call.calldata(),
        Hash.sha3String(canonical),
        TransactionOperationStatus.PREPARED,
        now,
        now);
  }

  public static TransactionOperation forPayment(
      PaymentId paymentId,
      MerchantId merchantId,
      TransactionOperationType type,
      TransactionCall call,
      Instant now) {
    return create("PAYMENT", paymentId.value(), merchantId, type, call, now);
  }

  public static TransactionOperation forWithdrawal(
      UUID operationId,
      UUID withdrawalId,
      MerchantId merchantId,
      TransactionCall call,
      Instant now) {
    return createWithId(
        operationId,
        "WITHDRAWAL",
        withdrawalId,
        merchantId,
        TransactionOperationType.ERC20_TRANSFER,
        call,
        now);
  }

  public TransactionCall call() {
    return new TransactionCall(chainId, signerAddress, targetAddress, valueWei, calldata);
  }

  public TransactionOperation withStatus(TransactionOperationStatus target, Instant now) {
    return new TransactionOperation(
        id,
        aggregateType,
        aggregateId,
        merchantId,
        type,
        chainId,
        signerAddress,
        targetAddress,
        valueWei,
        calldata,
        intentHash,
        target,
        createdAt,
        now);
  }
}
