package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.nonce.NonceScope;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Process-local adapter used by unit tests and non-PostgreSQL profiles. */
public final class InMemoryTransactionRuntimeStore implements TransactionRuntimeStore {
  private final Map<UUID, TransactionOperation> operations = new HashMap<>();
  private final Map<OperationKey, UUID> operationKeys = new HashMap<>();
  private final Map<UUID, NonceReservation> reservations = new HashMap<>();
  private final Map<NonceKey, UUID> nonceOwners = new HashMap<>();
  private final Map<NonceScope, BigInteger> nextNonces = new HashMap<>();
  private final Map<UUID, TransactionAttempt> attempts = new HashMap<>();

  @Override
  public synchronized TransactionOperation createOrGetOperation(TransactionOperation operation) {
    OperationKey key =
        new OperationKey(operation.aggregateType(), operation.aggregateId(), operation.type());
    UUID existingId = operationKeys.get(key);
    if (existingId != null) {
      TransactionOperation existing = operations.get(existingId);
      if (!existing.intentHash().equals(operation.intentHash())) {
        throw new IllegalStateException("Operation key already exists with another immutable intent");
      }
      return existing;
    }
    operations.put(operation.id(), operation);
    operationKeys.put(key, operation.id());
    return operation;
  }

  @Override
  public synchronized Optional<TransactionOperation> findOperation(UUID operationId) {
    return Optional.ofNullable(operations.get(operationId));
  }

  @Override
  public synchronized Optional<TransactionOperation> findOperation(
      String aggregateType, UUID aggregateId, TransactionOperationType type) {
    UUID id = operationKeys.get(new OperationKey(aggregateType, aggregateId, type));
    return id == null ? Optional.empty() : Optional.of(operations.get(id));
  }

  @Override
  public synchronized List<TransactionOperation> findOperations(
      String aggregateType, UUID aggregateId) {
    return operations.values().stream()
        .filter(operation -> operation.aggregateType().equals(aggregateType))
        .filter(operation -> operation.aggregateId().equals(aggregateId))
        .sorted(Comparator.comparing(TransactionOperation::createdAt))
        .toList();
  }

  @Override
  public synchronized void saveOperation(TransactionOperation operation) {
    if (!operations.containsKey(operation.id())) {
      throw new IllegalStateException("Cannot update an unknown transaction operation");
    }
    operations.put(operation.id(), operation);
  }

  @Override
  public synchronized NonceReservation reserveNonce(
      UUID operationId,
      ChainId chainId,
      EvmAddress signerAddress,
      BigInteger networkPendingNonce,
      Instant now) {
    NonceReservation existing = reservations.get(operationId);
    if (existing != null) {
      return existing;
    }
    NonceScope scope = new NonceScope(chainId, signerAddress);
    BigInteger next = nextNonces.getOrDefault(scope, networkPendingNonce).max(networkPendingNonce);
    NonceKey nonceKey = new NonceKey(chainId, signerAddress, next);
    if (nonceOwners.containsKey(nonceKey)) {
      throw new IllegalStateException("Nonce is already reserved by another operation");
    }
    NonceReservation reservation =
        new NonceReservation(UUID.randomUUID(), operationId, chainId, signerAddress, next, now);
    reservations.put(operationId, reservation);
    nonceOwners.put(nonceKey, operationId);
    nextNonces.put(scope, next.add(BigInteger.ONE));
    return reservation;
  }

  @Override
  public synchronized Optional<NonceReservation> findReservation(UUID operationId) {
    return Optional.ofNullable(reservations.get(operationId));
  }

  @Override
  public synchronized TransactionAttempt createAttempt(TransactionAttempt attempt) {
    List<TransactionAttempt> existing = attemptsFor(attempt.operationId());
    int expected = existing.size() + 1;
    if (attempt.sequence() != expected) {
      throw new IllegalStateException("Attempt sequence is not append-only");
    }
    if (attempt.sequence() > 1
        && existing.stream().noneMatch(value -> value.id().equals(attempt.replacesAttemptId()))) {
      throw new IllegalStateException("Replacement attempt must reference an existing attempt");
    }
    attempts.put(attempt.id(), attempt);
    return attempt;
  }

  @Override
  public synchronized void saveAttempt(TransactionAttempt attempt) {
    if (!attempts.containsKey(attempt.id())) {
      throw new IllegalStateException("Cannot update an unknown transaction attempt");
    }
    attempts.put(attempt.id(), attempt);
  }

  @Override
  public synchronized Optional<TransactionAttempt> findLatestAttempt(UUID operationId) {
    return attemptsFor(operationId).stream()
        .max(Comparator.comparingInt(TransactionAttempt::sequence));
  }

  @Override
  public synchronized Optional<TransactionAttempt> findAttempt(TransactionHash transactionHash) {
    return attempts.values().stream()
        .filter(attempt -> transactionHash.equals(attempt.transactionHash()))
        .findFirst();
  }

  @Override
  public synchronized List<TransactionAttempt> findAttempts(UUID operationId) {
    return List.copyOf(attemptsFor(operationId));
  }

  private List<TransactionAttempt> attemptsFor(UUID operationId) {
    List<TransactionAttempt> result = new ArrayList<>();
    attempts.values().stream()
        .filter(attempt -> attempt.operationId().equals(operationId))
        .sorted(Comparator.comparingInt(TransactionAttempt::sequence))
        .forEach(result::add);
    return result;
  }

  private record OperationKey(
      String aggregateType, UUID aggregateId, TransactionOperationType type) {}

  private record NonceKey(ChainId chainId, EvmAddress signerAddress, BigInteger nonce) {}
}
