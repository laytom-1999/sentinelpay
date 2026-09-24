package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionHash;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Append-only attempt evidence. Status updates never change its nonce, payload, or replacement link. */
public record TransactionAttempt(
    UUID id,
    UUID operationId,
    int sequence,
    UUID nonceReservationId,
    BigInteger nonce,
    TransactionAttemptStatus status,
    String unsignedPayloadHash,
    String rawTransaction,
    String signedPayloadHash,
    TransactionHash transactionHash,
    BigInteger gasLimit,
    BigInteger maxPriorityFeePerGas,
    BigInteger maxFeePerGas,
    UUID replacesAttemptId,
    String providerHost,
    String failureCode,
    Instant createdAt,
    Instant updatedAt) {
  public TransactionAttempt {
    Objects.requireNonNull(id, "Attempt ID must not be null");
    Objects.requireNonNull(operationId, "Operation ID must not be null");
    Objects.requireNonNull(nonceReservationId, "Nonce reservation ID must not be null");
    Objects.requireNonNull(nonce, "Nonce must not be null");
    Objects.requireNonNull(status, "Attempt status must not be null");
    Objects.requireNonNull(unsignedPayloadHash, "Unsigned payload hash must not be null");
    Objects.requireNonNull(gasLimit, "Gas limit must not be null");
    Objects.requireNonNull(maxPriorityFeePerGas, "Priority fee must not be null");
    Objects.requireNonNull(maxFeePerGas, "Max fee must not be null");
    Objects.requireNonNull(createdAt, "Creation time must not be null");
    Objects.requireNonNull(updatedAt, "Update time must not be null");
    if (sequence <= 0
        || nonce.signum() < 0
        || gasLimit.signum() <= 0
        || maxPriorityFeePerGas.signum() < 0
        || maxFeePerGas.signum() <= 0
        || updatedAt.isBefore(createdAt)) {
      throw new IllegalArgumentException("Attempt sequence, numeric fields, or timestamps are invalid");
    }
  }

  public static TransactionAttempt prepared(
      UUID operationId,
      int sequence,
      NonceReservation reservation,
      PreparedTransaction prepared,
      UUID replacesAttemptId,
      Instant now) {
    return new TransactionAttempt(
        UUID.randomUUID(),
        operationId,
        sequence,
        reservation.id(),
        reservation.nonce(),
        TransactionAttemptStatus.PREPARED,
        prepared.unsignedPayloadHash(),
        null,
        null,
        null,
        prepared.gasLimit(),
        prepared.maxPriorityFeePerGas(),
        prepared.maxFeePerGas(),
        replacesAttemptId,
        null,
        null,
        now,
        now);
  }

  public PreparedTransaction preparedTransaction(TransactionOperation operation) {
    PreparedTransaction prepared =
        PreparedTransaction.create(
            operation.call(), nonce, gasLimit, maxPriorityFeePerGas, maxFeePerGas);
    if (!prepared.unsignedPayloadHash().equals(unsignedPayloadHash)) {
      throw new IllegalStateException("Persisted unsigned payload hash does not match operation fields");
    }
    return prepared;
  }

  public SignedTransaction signedTransaction(TransactionOperation operation) {
    if (rawTransaction == null || transactionHash == null) {
      throw new IllegalStateException("Attempt does not contain signed payload evidence");
    }
    return new SignedTransaction(preparedTransaction(operation), rawTransaction, transactionHash);
  }

  public TransactionAttempt signed(SignedTransaction signed, Instant now) {
    return transition(
        TransactionAttemptStatus.SIGNED,
        signed.rawTransaction(),
        signed.transactionHash().value(),
        signed.transactionHash(),
        null,
        null,
        now);
  }

  public TransactionAttempt accepted(String provider, Instant now) {
    return transition(
        TransactionAttemptStatus.BROADCAST_ACCEPTED,
        rawTransaction,
        signedPayloadHash,
        transactionHash,
        provider,
        null,
        now);
  }

  public TransactionAttempt unknown(String failure, Instant now) {
    return transition(
        TransactionAttemptStatus.BROADCAST_UNKNOWN,
        rawTransaction,
        signedPayloadHash,
        transactionHash,
        providerHost,
        failure,
        now);
  }

  public TransactionAttempt confirmed(Instant now) {
    return terminal(TransactionAttemptStatus.CONFIRMED, null, now);
  }

  public TransactionAttempt finalizedAt(Instant now) {
    return terminal(TransactionAttemptStatus.FINALIZED, null, now);
  }

  public TransactionAttempt rejected(String failure, Instant now) {
    return terminal(TransactionAttemptStatus.REJECTED, failure, now);
  }

  public TransactionAttempt dropped(String failure, Instant now) {
    return terminal(TransactionAttemptStatus.DROPPED, failure, now);
  }

  public TransactionAttempt reorged(String evidence, Instant now) {
    return terminal(TransactionAttemptStatus.REORGED, evidence, now);
  }

  private TransactionAttempt terminal(
      TransactionAttemptStatus target, String failure, Instant now) {
    return transition(
        target,
        rawTransaction,
        signedPayloadHash,
        transactionHash,
        providerHost,
        failure,
        now);
  }

  private TransactionAttempt transition(
      TransactionAttemptStatus target,
      String raw,
      String signedHash,
      TransactionHash hash,
      String provider,
      String failure,
      Instant now) {
    return new TransactionAttempt(
        id,
        operationId,
        sequence,
        nonceReservationId,
        nonce,
        target,
        unsignedPayloadHash,
        raw,
        signedHash,
        hash,
        gasLimit,
        maxPriorityFeePerGas,
        maxFeePerGas,
        replacesAttemptId,
        provider,
        failure,
        createdAt,
        now);
  }
}
