package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence boundary for operations, attempts, and signer nonce ownership. */
public interface TransactionRuntimeStore {
  TransactionOperation createOrGetOperation(TransactionOperation operation);

  Optional<TransactionOperation> findOperation(UUID operationId);

  Optional<TransactionOperation> findOperation(
      String aggregateType, UUID aggregateId, TransactionOperationType type);

  List<TransactionOperation> findOperations(String aggregateType, UUID aggregateId);

  void saveOperation(TransactionOperation operation);

  NonceReservation reserveNonce(
      UUID operationId,
      ChainId chainId,
      EvmAddress signerAddress,
      BigInteger networkPendingNonce,
      Instant now);

  Optional<NonceReservation> findReservation(UUID operationId);

  TransactionAttempt createAttempt(TransactionAttempt attempt);

  void saveAttempt(TransactionAttempt attempt);

  Optional<TransactionAttempt> findLatestAttempt(UUID operationId);

  Optional<TransactionAttempt> findAttempt(TransactionHash transactionHash);

  List<TransactionAttempt> findAttempts(UUID operationId);
}
