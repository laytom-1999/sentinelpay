package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.BroadcastResult;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.gateway.TransactionHash;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Crash-recoverable transaction runtime. Every unsigned and signed payload is persisted before the
 * next external side effect. Recovery never re-signs or allocates a new nonce for an existing attempt.
 */
public final class TransactionExecutionService {
  private final TransactionRuntimeStore store;
  private final ChainGateway gateway;
  private final Clock clock;

  public TransactionExecutionService(
      TransactionRuntimeStore store, ChainGateway gateway, Clock clock) {
    this.store = Objects.requireNonNull(store, "Transaction runtime store must not be null");
    this.gateway = Objects.requireNonNull(gateway, "Chain gateway must not be null");
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  public TransactionExecutionResult execute(
      TransactionOperation requested, TransactionFeePolicy feePolicy) {
    Objects.requireNonNull(requested, "Transaction operation must not be null");
    Objects.requireNonNull(feePolicy, "Fee policy must not be null");
    if (requested.type() == TransactionOperationType.SAFE_ERC20_TRANSFER) {
      throw new IllegalStateException(
          "Safe ERC20 operations require exact-hash approved execution");
    }
    TransactionOperation operation = store.createOrGetOperation(requested);
    Optional<TransactionAttempt> latest = store.findLatestAttempt(operation.id());
    if (latest.isEmpty()) {
      PreparedTransactionExecution prepared = prepare(operation, feePolicy);
      return signAndBroadcast(prepared.operation(), prepared.attempt(), false);
    }
    return resume(operation, latest.orElseThrow());
  }

  /**
   * Reserves the nonce and persists the exact unsigned transaction, but never signs or broadcasts.
   * This is the boundary used by approval-gated execution workflows.
   */
  public PreparedTransactionExecution prepare(
      TransactionOperation requested, TransactionFeePolicy feePolicy) {
    Objects.requireNonNull(requested, "Transaction operation must not be null");
    Objects.requireNonNull(feePolicy, "Fee policy must not be null");
    TransactionOperation operation = store.createOrGetOperation(requested);
    Optional<TransactionAttempt> existing = store.findLatestAttempt(operation.id());
    if (existing.isPresent()) {
      TransactionAttempt attempt = existing.orElseThrow();
      if (attempt.status() != TransactionAttemptStatus.PREPARED) {
        throw new IllegalStateException("Transaction operation has already started execution");
      }
      return new PreparedTransactionExecution(
          operation, attempt, attempt.preparedTransaction(operation));
    }
    var networkNonce = gateway.pendingNonce(operation.chainId(), operation.signerAddress());
    NonceReservation reservation =
        store.reserveNonce(
            operation.id(),
            operation.chainId(),
            operation.signerAddress(),
            networkNonce,
            clock.instant());
    PreparedTransaction prepared = gateway.prepare(operation.call(), reservation.nonce(), feePolicy);
    TransactionAttempt attempt =
        store.createAttempt(
            TransactionAttempt.prepared(
                operation.id(), 1, reservation, prepared, null, clock.instant()));
    return new PreparedTransactionExecution(operation, attempt, prepared);
  }

  /** Signs and broadcasts only when the caller presents the approved exact unsigned payload hash. */
  public TransactionExecutionResult executePrepared(
      UUID operationId, String expectedUnsignedPayloadHash) {
    Objects.requireNonNull(operationId, "Operation id must not be null");
    Objects.requireNonNull(expectedUnsignedPayloadHash, "Approved payload hash must not be null");
    TransactionOperation operation =
        store
            .findOperation(operationId)
            .orElseThrow(() -> new IllegalArgumentException("Unknown operation"));
    TransactionAttempt attempt =
        store
            .findLatestAttempt(operationId)
            .orElseThrow(() -> new IllegalStateException("Operation has no prepared attempt"));
    if (!attempt.unsignedPayloadHash().equals(expectedUnsignedPayloadHash)) {
      throw new IllegalArgumentException(
          "Unsigned transaction payload hash does not match approval");
    }
    return resume(operation, attempt);
  }

  /** Explicit/manual replacement only; callers must expose their own authorization and approval. */
  public TransactionExecutionResult replace(UUID operationId, TransactionFeePolicy basePolicy) {
    TransactionOperation operation =
        store.findOperation(operationId).orElseThrow(() -> new IllegalArgumentException("Unknown operation"));
    if (operation.type() == TransactionOperationType.SAFE_ERC20_TRANSFER) {
      throw new IllegalStateException(
          "Safe ERC20 replacement requires a new payload and a new approval");
    }
    TransactionAttempt previous =
        store.findLatestAttempt(operationId)
            .orElseThrow(() -> new IllegalStateException("Operation has no attempt to replace"));
    if (previous.status() == TransactionAttemptStatus.CONFIRMED
        || previous.status() == TransactionAttemptStatus.FINALIZED
        || previous.status() == TransactionAttemptStatus.REJECTED) {
      throw new IllegalStateException("A terminal or rejected attempt cannot be replaced");
    }
    NonceReservation reservation =
        store.findReservation(operationId)
            .orElseThrow(() -> new IllegalStateException("Operation has no nonce reservation"));
    TransactionFeePolicy replacementPolicy =
        basePolicy.replacementFor(
            previous.maxPriorityFeePerGas(), previous.maxFeePerGas());
    PreparedTransaction prepared =
        gateway.prepare(operation.call(), reservation.nonce(), replacementPolicy);
    TransactionAttempt replacement =
        store.createAttempt(
            TransactionAttempt.prepared(
                operation.id(),
                previous.sequence() + 1,
                reservation,
                prepared,
                previous.id(),
                clock.instant()));
    return signAndBroadcast(operation, replacement, false);
  }

  public void markConfirmed(TransactionHash transactionHash) {
    updateAttempt(transactionHash, TransactionAttemptStatus.CONFIRMED, null);
  }

  public void markFinalized(TransactionHash transactionHash) {
    updateAttempt(transactionHash, TransactionAttemptStatus.FINALIZED, null);
  }

  public void markDropped(TransactionHash transactionHash, String failureCode) {
    updateAttempt(transactionHash, TransactionAttemptStatus.DROPPED, failureCode);
  }

  public void markReorged(TransactionHash transactionHash, String evidence) {
    updateAttempt(transactionHash, TransactionAttemptStatus.REORGED, evidence);
  }

  private TransactionExecutionResult resume(
      TransactionOperation operation, TransactionAttempt attempt) {
    return switch (attempt.status()) {
      case PREPARED -> signAndBroadcast(operation, attempt, false);
      case SIGNED, BROADCAST_UNKNOWN -> recoverOrBroadcast(operation, attempt);
      case BROADCAST_ACCEPTED -> result(operation, attempt, TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED);
      case CONFIRMED -> result(operation, attempt, TransactionExecutionResult.Outcome.CONFIRMED);
      case FINALIZED -> result(operation, attempt, TransactionExecutionResult.Outcome.FINALIZED);
      case REJECTED, DROPPED, REORGED ->
          throw new IllegalStateException("Transaction attempt requires explicit operator action");
    };
  }

  private TransactionExecutionResult recoverOrBroadcast(
      TransactionOperation operation, TransactionAttempt attempt) {
    Optional<io.sentinelpay.chain.gateway.ChainReceipt> receipt;
    try {
      receipt = gateway.findReceipt(attempt.transactionHash());
    } catch (ChainGatewayException unavailable) {
      return unknown(operation, attempt, unavailable.code());
    }
    if (receipt.isPresent()) {
      if (!receipt.orElseThrow().successful()) {
        TransactionAttempt dropped =
            attempt.dropped("TRANSACTION_REVERTED", clock.instant());
        store.saveAttempt(dropped);
        store.saveOperation(
            operation.withStatus(TransactionOperationStatus.DROPPED, clock.instant()));
        throw new ChainGatewayException(
            "TRANSACTION_REVERTED", "The persisted transaction reverted on chain");
      }
      TransactionAttempt confirmed = attempt.confirmed(clock.instant());
      store.saveAttempt(confirmed);
      TransactionOperation updated =
          operation.withStatus(TransactionOperationStatus.CONFIRMED, clock.instant());
      store.saveOperation(updated);
      return result(updated, confirmed, TransactionExecutionResult.Outcome.CONFIRMED);
    }
    try {
      if (gateway.transactionKnown(attempt.transactionHash())) {
        TransactionAttempt accepted = attempt.accepted("recovered-by-local-hash", clock.instant());
        store.saveAttempt(accepted);
        TransactionOperation updated =
            operation.withStatus(TransactionOperationStatus.BROADCAST_ACCEPTED, clock.instant());
        store.saveOperation(updated);
        return result(updated, accepted, TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED);
      }
      var networkPendingNonce =
          gateway.pendingNonce(operation.chainId(), operation.signerAddress());
      if (networkPendingNonce.compareTo(attempt.nonce()) > 0) {
        return unknown(operation, attempt, "NONCE_ALREADY_CONSUMED");
      }
    } catch (ChainGatewayException unavailable) {
      return unknown(operation, attempt, unavailable.code());
    }
    return broadcast(operation, attempt, attempt.signedTransaction(operation));
  }

  private TransactionExecutionResult unknown(
      TransactionOperation operation, TransactionAttempt attempt, String failureCode) {
    TransactionAttempt unknown = attempt.unknown(failureCode, clock.instant());
    store.saveAttempt(unknown);
    TransactionOperation updated =
        operation.withStatus(TransactionOperationStatus.BROADCAST_UNKNOWN, clock.instant());
    store.saveOperation(updated);
    return result(updated, unknown, TransactionExecutionResult.Outcome.BROADCAST_UNKNOWN);
  }

  private TransactionExecutionResult signAndBroadcast(
      TransactionOperation operation, TransactionAttempt attempt, boolean recovery) {
    SignedTransaction signed = gateway.sign(attempt.preparedTransaction(operation));
    TransactionAttempt signedAttempt = attempt.signed(signed, clock.instant());
    store.saveAttempt(signedAttempt);
    TransactionOperation signedOperation =
        operation.withStatus(TransactionOperationStatus.SIGNED, clock.instant());
    store.saveOperation(signedOperation);
    return recovery
        ? recoverOrBroadcast(signedOperation, signedAttempt)
        : broadcast(signedOperation, signedAttempt, signed);
  }

  private TransactionExecutionResult broadcast(
      TransactionOperation operation,
      TransactionAttempt attempt,
      SignedTransaction signed) {
    try {
      BroadcastResult broadcast = gateway.broadcast(signed);
      TransactionAttempt accepted = attempt.accepted(broadcast.providerHost(), broadcast.acceptedAt());
      store.saveAttempt(accepted);
      TransactionOperation updated =
          operation.withStatus(
              TransactionOperationStatus.BROADCAST_ACCEPTED, broadcast.acceptedAt());
      store.saveOperation(updated);
      return result(updated, accepted, TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED);
    } catch (ChainGatewayException exception) {
      if (exception.broadcastUnknown()) {
        TransactionAttempt unknown = attempt.unknown(exception.code(), clock.instant());
        store.saveAttempt(unknown);
        TransactionOperation updated =
            operation.withStatus(TransactionOperationStatus.BROADCAST_UNKNOWN, clock.instant());
        store.saveOperation(updated);
        return result(updated, unknown, TransactionExecutionResult.Outcome.BROADCAST_UNKNOWN);
      }
      TransactionAttempt rejected = attempt.rejected(exception.code(), clock.instant());
      store.saveAttempt(rejected);
      store.saveOperation(operation.withStatus(TransactionOperationStatus.FAILED, clock.instant()));
      throw exception;
    }
  }

  private void updateAttempt(
      TransactionHash transactionHash,
      TransactionAttemptStatus target,
      String evidence) {
    TransactionAttempt attempt =
        store.findAttempt(transactionHash)
            .orElseThrow(() -> new IllegalArgumentException("Unknown transaction attempt"));
    Instant now = clock.instant();
    TransactionAttempt updated =
        switch (target) {
          case CONFIRMED -> attempt.confirmed(now);
          case FINALIZED -> attempt.finalizedAt(now);
          case DROPPED -> attempt.dropped(Objects.requireNonNull(evidence), now);
          case REORGED -> attempt.reorged(Objects.requireNonNull(evidence), now);
          default -> throw new IllegalArgumentException("Unsupported lifecycle update");
        };
    store.saveAttempt(updated);
    TransactionOperation operation =
        store.findOperation(attempt.operationId()).orElseThrow();
    TransactionOperationStatus operationStatus =
        switch (target) {
          case CONFIRMED -> TransactionOperationStatus.CONFIRMED;
          case FINALIZED -> TransactionOperationStatus.FINALIZED;
          case DROPPED -> TransactionOperationStatus.DROPPED;
          case REORGED -> TransactionOperationStatus.REORGED;
          default -> throw new IllegalArgumentException("Unsupported lifecycle update");
        };
    store.saveOperation(operation.withStatus(operationStatus, now));
  }

  private static TransactionExecutionResult result(
      TransactionOperation operation,
      TransactionAttempt attempt,
      TransactionExecutionResult.Outcome outcome) {
    return new TransactionExecutionResult(operation, attempt, outcome);
  }
}
