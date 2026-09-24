package io.sentinelpay.app.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.transaction.NonceReservation;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** Low-cardinality metrics, traces, and structured lifecycle logs around the durable runtime. */
public final class InstrumentedTransactionRuntimeStore implements TransactionRuntimeStore {
  static final String ATTEMPT_TRANSITION_METRIC = "sentinelpay.transaction.attempt.transitions";
  static final String NONCE_RESERVATION_METRIC = "sentinelpay.transaction.nonce.reservations";
  static final String UNKNOWN_BROADCAST_METRIC = "sentinelpay.transaction.broadcast.unknown";
  static final String REPLACEMENT_METRIC = "sentinelpay.transaction.replacements";

  private static final Logger LOGGER =
      Logger.getLogger(InstrumentedTransactionRuntimeStore.class.getName());

  private final TransactionRuntimeStore delegate;
  private final MeterRegistry meters;
  private final OperationalObservation observations;

  public InstrumentedTransactionRuntimeStore(
      TransactionRuntimeStore delegate,
      MeterRegistry meters,
      OperationalObservation observations) {
    this.delegate = delegate;
    this.meters = meters;
    this.observations = observations;
  }

  @Override
  public TransactionOperation createOrGetOperation(TransactionOperation operation) {
    return observed("createOrGetOperation", () -> delegate.createOrGetOperation(operation));
  }

  @Override
  public Optional<TransactionOperation> findOperation(UUID operationId) {
    return delegate.findOperation(operationId);
  }

  @Override
  public Optional<TransactionOperation> findOperation(
      String aggregateType, UUID aggregateId, TransactionOperationType type) {
    return delegate.findOperation(aggregateType, aggregateId, type);
  }

  @Override
  public List<TransactionOperation> findOperations(String aggregateType, UUID aggregateId) {
    return delegate.findOperations(aggregateType, aggregateId);
  }

  @Override
  public void saveOperation(TransactionOperation operation) {
    observed(
        "saveOperation",
        () -> {
          delegate.saveOperation(operation);
          return operation;
        });
  }

  @Override
  public NonceReservation reserveNonce(
      UUID operationId,
      ChainId chainId,
      EvmAddress signerAddress,
      BigInteger networkPendingNonce,
      Instant now) {
    boolean alreadyReserved = delegate.findReservation(operationId).isPresent();
    NonceReservation reservation =
        observed(
            "reserveNonce",
            () ->
                delegate.reserveNonce(
                    operationId, chainId, signerAddress, networkPendingNonce, now));
    Counter.builder(NONCE_RESERVATION_METRIC)
        .tag("result", alreadyReserved ? "reused" : "allocated")
        .register(meters)
        .increment();
    LOGGER.fine(
        () ->
            "transaction_nonce operationId="
                + operationId
                + " chainId="
                + chainId.value()
                + " nonce="
                + reservation.nonce()
                + " result="
                + (alreadyReserved ? "reused" : "allocated"));
    return reservation;
  }

  @Override
  public Optional<NonceReservation> findReservation(UUID operationId) {
    return delegate.findReservation(operationId);
  }

  @Override
  public TransactionAttempt createAttempt(TransactionAttempt attempt) {
    TransactionAttempt created =
        observed("createAttempt", () -> delegate.createAttempt(attempt));
    recordAttempt(created);
    if (created.replacesAttemptId() != null) {
      Counter.builder(REPLACEMENT_METRIC).register(meters).increment();
    }
    return created;
  }

  @Override
  public void saveAttempt(TransactionAttempt attempt) {
    observed(
        "saveAttempt",
        () -> {
          delegate.saveAttempt(attempt);
          return attempt;
        });
    recordAttempt(attempt);
  }

  @Override
  public Optional<TransactionAttempt> findLatestAttempt(UUID operationId) {
    return delegate.findLatestAttempt(operationId);
  }

  @Override
  public Optional<TransactionAttempt> findAttempt(TransactionHash transactionHash) {
    return delegate.findAttempt(transactionHash);
  }

  @Override
  public List<TransactionAttempt> findAttempts(UUID operationId) {
    return delegate.findAttempts(operationId);
  }

  private void recordAttempt(TransactionAttempt attempt) {
    Counter.builder(ATTEMPT_TRANSITION_METRIC)
        .tag("status", attempt.status().name())
        .register(meters)
        .increment();
    if (attempt.status()
        == io.sentinelpay.chain.transaction.TransactionAttemptStatus.BROADCAST_UNKNOWN) {
      Counter.builder(UNKNOWN_BROADCAST_METRIC).register(meters).increment();
    }
    LOGGER.fine(
        () ->
            "transaction_attempt operationId="
                + attempt.operationId()
                + " attemptId="
                + attempt.id()
                + " sequence="
                + attempt.sequence()
                + " nonce="
                + attempt.nonce()
                + " status="
                + attempt.status()
                + " txHash="
                + (attempt.transactionHash() == null ? "none" : attempt.transactionHash().value()));
  }

  private <T> T observed(String operation, Supplier<T> work) {
    return observations.observe("sentinelpay.transaction.runtime", operation, work);
  }
}
