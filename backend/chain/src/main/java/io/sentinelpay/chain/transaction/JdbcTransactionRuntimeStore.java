package io.sentinelpay.chain.transaction;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

/** PostgreSQL transaction-runtime adapter with row-locked nonce allocation across JVMs. */
public final class JdbcTransactionRuntimeStore implements TransactionRuntimeStore {
  private static final String OPERATION_COLUMNS =
      """
      select id, aggregate_type, aggregate_id, merchant_id, operation_type, chain_id,
             signer_address, target_address, value_wei, calldata, intent_hash, status,
             created_at, updated_at
        from transaction_operation
      """;
  private static final String ATTEMPT_COLUMNS =
      """
      select id, operation_id, sequence, nonce_reservation_id, nonce, status,
             unsigned_payload_hash, raw_transaction, signed_payload_hash, tx_hash,
             gas_limit, max_priority_fee_per_gas, max_fee_per_gas, replaces_attempt_id,
             provider_host, failure_code, created_at, updated_at
        from transaction_attempt
      """;

  private final DataSource dataSource;

  public JdbcTransactionRuntimeStore(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  @Override
  public TransactionOperation createOrGetOperation(TransactionOperation operation) {
    String sql =
        """
        insert into transaction_operation (
          id, aggregate_type, aggregate_id, merchant_id, operation_type, chain_id,
          signer_address, target_address, value_wei, calldata, intent_hash, status,
          created_at, updated_at)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        on conflict (aggregate_type, aggregate_id, operation_type) do nothing
        """;
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      bindOperation(statement, operation);
      if (statement.executeUpdate() == 1) {
        return operation;
      }
      TransactionOperation existing =
          findOperation(operation.aggregateType(), operation.aggregateId(), operation.type())
              .orElseThrow();
      if (!existing.intentHash().equals(operation.intentHash())) {
        throw new IllegalStateException("Operation key already exists with another immutable intent");
      }
      return existing;
    } catch (SQLException exception) {
      throw failure("Unable to persist transaction operation", exception);
    }
  }

  @Override
  public Optional<TransactionOperation> findOperation(UUID operationId) {
    return queryOperation(OPERATION_COLUMNS + " where id = ?", operationId);
  }

  @Override
  public Optional<TransactionOperation> findOperation(
      String aggregateType, UUID aggregateId, TransactionOperationType type) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                OPERATION_COLUMNS
                    + " where aggregate_type = ? and aggregate_id = ? and operation_type = ?")) {
      statement.setString(1, aggregateType);
      statement.setObject(2, aggregateId);
      statement.setString(3, type.name());
      return readOperation(statement);
    } catch (SQLException exception) {
      throw failure("Unable to read transaction operation", exception);
    }
  }

  @Override
  public List<TransactionOperation> findOperations(String aggregateType, UUID aggregateId) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                OPERATION_COLUMNS
                    + " where aggregate_type = ? and aggregate_id = ? order by created_at, id")) {
      statement.setString(1, aggregateType);
      statement.setObject(2, aggregateId);
      List<TransactionOperation> result = new ArrayList<>();
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          result.add(mapOperation(rows));
        }
      }
      return List.copyOf(result);
    } catch (SQLException exception) {
      throw failure("Unable to list transaction operations", exception);
    }
  }

  @Override
  public void saveOperation(TransactionOperation operation) {
    String sql =
        "update transaction_operation set status = ?, updated_at = ? where id = ? and intent_hash = ?";
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, operation.status().name());
      statement.setTimestamp(2, Timestamp.from(operation.updatedAt()));
      statement.setObject(3, operation.id());
      statement.setString(4, operation.intentHash());
      if (statement.executeUpdate() != 1) {
        throw new IllegalStateException("Cannot update an unknown or mutated operation");
      }
    } catch (SQLException exception) {
      throw failure("Unable to update transaction operation", exception);
    }
  }

  @Override
  public NonceReservation reserveNonce(
      UUID operationId,
      ChainId chainId,
      EvmAddress signerAddress,
      BigInteger networkPendingNonce,
      Instant now) {
    Optional<NonceReservation> existing = findReservation(operationId);
    if (existing.isPresent()) {
      return existing.orElseThrow();
    }
    try (Connection connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      try {
        initializeNonceState(connection, chainId, signerAddress, networkPendingNonce, now);
        BigInteger storedNext = lockNonceState(connection, chainId, signerAddress);
        BigInteger allocated = storedNext.max(networkPendingNonce);
        NonceReservation reservation =
            new NonceReservation(
                UUID.randomUUID(), operationId, chainId, signerAddress, allocated, now);
        insertReservation(connection, reservation);
        updateNonceState(
            connection, chainId, signerAddress, allocated.add(BigInteger.ONE), now);
        connection.commit();
        return reservation;
      } catch (SQLException | RuntimeException failure) {
        connection.rollback();
        Optional<NonceReservation> concurrent = findReservation(operationId);
        if (concurrent.isPresent()) {
          return concurrent.orElseThrow();
        }
        throw failure;
      }
    } catch (SQLException exception) {
      throw failure("Unable to reserve signer nonce", exception);
    }
  }

  @Override
  public Optional<NonceReservation> findReservation(UUID operationId) {
    String sql =
        """
        select id, operation_id, chain_id, signer_address, nonce, created_at
          from nonce_reservation where operation_id = ?
        """;
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, operationId);
      try (ResultSet rows = statement.executeQuery()) {
        return rows.next() ? Optional.of(mapReservation(rows)) : Optional.empty();
      }
    } catch (SQLException exception) {
      throw failure("Unable to read nonce reservation", exception);
    }
  }

  @Override
  public TransactionAttempt createAttempt(TransactionAttempt attempt) {
    String sql =
        """
        insert into transaction_attempt (
          id, operation_id, sequence, nonce_reservation_id, nonce, status,
          unsigned_payload_hash, raw_transaction, signed_payload_hash, tx_hash,
          gas_limit, max_priority_fee_per_gas, max_fee_per_gas, replaces_attempt_id,
          provider_host, failure_code, created_at, updated_at)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      bindAttempt(statement, attempt);
      statement.executeUpdate();
      return attempt;
    } catch (SQLException exception) {
      throw failure("Unable to append transaction attempt", exception);
    }
  }

  @Override
  public void saveAttempt(TransactionAttempt attempt) {
    String sql =
        """
        update transaction_attempt
           set status = ?, raw_transaction = ?, signed_payload_hash = ?, tx_hash = ?,
               provider_host = ?, failure_code = ?, updated_at = ?
         where id = ? and unsigned_payload_hash = ? and nonce = ?
        """;
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, attempt.status().name());
      nullable(statement, 2, attempt.rawTransaction());
      nullable(statement, 3, attempt.signedPayloadHash());
      nullable(statement, 4, attempt.transactionHash() == null ? null : attempt.transactionHash().value());
      nullable(statement, 5, attempt.providerHost());
      nullable(statement, 6, attempt.failureCode());
      statement.setTimestamp(7, Timestamp.from(attempt.updatedAt()));
      statement.setObject(8, attempt.id());
      statement.setString(9, attempt.unsignedPayloadHash());
      statement.setBigDecimal(10, decimal(attempt.nonce()));
      if (statement.executeUpdate() != 1) {
        throw new IllegalStateException("Cannot update an unknown or mutated attempt");
      }
    } catch (SQLException exception) {
      throw failure("Unable to update transaction attempt", exception);
    }
  }

  @Override
  public Optional<TransactionAttempt> findLatestAttempt(UUID operationId) {
    return queryAttempt(
        ATTEMPT_COLUMNS + " where operation_id = ? order by sequence desc limit 1", operationId);
  }

  @Override
  public Optional<TransactionAttempt> findAttempt(TransactionHash transactionHash) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(ATTEMPT_COLUMNS + " where tx_hash = ?")) {
      statement.setString(1, transactionHash.value());
      return readAttempt(statement);
    } catch (SQLException exception) {
      throw failure("Unable to read transaction attempt by hash", exception);
    }
  }

  @Override
  public List<TransactionAttempt> findAttempts(UUID operationId) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                ATTEMPT_COLUMNS + " where operation_id = ? order by sequence")) {
      statement.setObject(1, operationId);
      List<TransactionAttempt> result = new ArrayList<>();
      try (ResultSet rows = statement.executeQuery()) {
        while (rows.next()) {
          result.add(mapAttempt(rows));
        }
      }
      return List.copyOf(result);
    } catch (SQLException exception) {
      throw failure("Unable to list transaction attempts", exception);
    }
  }

  private Optional<TransactionOperation> queryOperation(String sql, UUID id) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, id);
      return readOperation(statement);
    } catch (SQLException exception) {
      throw failure("Unable to read transaction operation", exception);
    }
  }

  private Optional<TransactionAttempt> queryAttempt(String sql, UUID id) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setObject(1, id);
      return readAttempt(statement);
    } catch (SQLException exception) {
      throw failure("Unable to read transaction attempt", exception);
    }
  }

  private static Optional<TransactionOperation> readOperation(PreparedStatement statement)
      throws SQLException {
    try (ResultSet rows = statement.executeQuery()) {
      return rows.next() ? Optional.of(mapOperation(rows)) : Optional.empty();
    }
  }

  private static Optional<TransactionAttempt> readAttempt(PreparedStatement statement)
      throws SQLException {
    try (ResultSet rows = statement.executeQuery()) {
      return rows.next() ? Optional.of(mapAttempt(rows)) : Optional.empty();
    }
  }

  private static TransactionOperation mapOperation(ResultSet rows) throws SQLException {
    return new TransactionOperation(
        rows.getObject("id", UUID.class),
        rows.getString("aggregate_type"),
        rows.getObject("aggregate_id", UUID.class),
        new MerchantId(rows.getString("merchant_id")),
        TransactionOperationType.valueOf(rows.getString("operation_type")),
        new ChainId(rows.getLong("chain_id")),
        EvmAddress.parse(rows.getString("signer_address")),
        EvmAddress.parse(rows.getString("target_address")),
        integer(rows, "value_wei"),
        rows.getString("calldata"),
        rows.getString("intent_hash"),
        TransactionOperationStatus.valueOf(rows.getString("status")),
        rows.getTimestamp("created_at").toInstant(),
        rows.getTimestamp("updated_at").toInstant());
  }

  private static NonceReservation mapReservation(ResultSet rows) throws SQLException {
    return new NonceReservation(
        rows.getObject("id", UUID.class),
        rows.getObject("operation_id", UUID.class),
        new ChainId(rows.getLong("chain_id")),
        EvmAddress.parse(rows.getString("signer_address")),
        integer(rows, "nonce"),
        rows.getTimestamp("created_at").toInstant());
  }

  private static TransactionAttempt mapAttempt(ResultSet rows) throws SQLException {
    String txHash = rows.getString("tx_hash");
    return new TransactionAttempt(
        rows.getObject("id", UUID.class),
        rows.getObject("operation_id", UUID.class),
        rows.getInt("sequence"),
        rows.getObject("nonce_reservation_id", UUID.class),
        integer(rows, "nonce"),
        TransactionAttemptStatus.valueOf(rows.getString("status")),
        rows.getString("unsigned_payload_hash"),
        rows.getString("raw_transaction"),
        rows.getString("signed_payload_hash"),
        txHash == null ? null : new TransactionHash(txHash),
        integer(rows, "gas_limit"),
        integer(rows, "max_priority_fee_per_gas"),
        integer(rows, "max_fee_per_gas"),
        rows.getObject("replaces_attempt_id", UUID.class),
        rows.getString("provider_host"),
        rows.getString("failure_code"),
        rows.getTimestamp("created_at").toInstant(),
        rows.getTimestamp("updated_at").toInstant());
  }

  private static void bindOperation(PreparedStatement statement, TransactionOperation operation)
      throws SQLException {
    statement.setObject(1, operation.id());
    statement.setString(2, operation.aggregateType());
    statement.setObject(3, operation.aggregateId());
    statement.setString(4, operation.merchantId().value());
    statement.setString(5, operation.type().name());
    statement.setLong(6, operation.chainId().value());
    statement.setString(7, operation.signerAddress().canonical());
    statement.setString(8, operation.targetAddress().canonical());
    statement.setBigDecimal(9, decimal(operation.valueWei()));
    statement.setString(10, operation.calldata());
    statement.setString(11, operation.intentHash());
    statement.setString(12, operation.status().name());
    statement.setTimestamp(13, Timestamp.from(operation.createdAt()));
    statement.setTimestamp(14, Timestamp.from(operation.updatedAt()));
  }

  private static void bindAttempt(PreparedStatement statement, TransactionAttempt attempt)
      throws SQLException {
    statement.setObject(1, attempt.id());
    statement.setObject(2, attempt.operationId());
    statement.setInt(3, attempt.sequence());
    statement.setObject(4, attempt.nonceReservationId());
    statement.setBigDecimal(5, decimal(attempt.nonce()));
    statement.setString(6, attempt.status().name());
    statement.setString(7, attempt.unsignedPayloadHash());
    nullable(statement, 8, attempt.rawTransaction());
    nullable(statement, 9, attempt.signedPayloadHash());
    nullable(statement, 10, attempt.transactionHash() == null ? null : attempt.transactionHash().value());
    statement.setBigDecimal(11, decimal(attempt.gasLimit()));
    statement.setBigDecimal(12, decimal(attempt.maxPriorityFeePerGas()));
    statement.setBigDecimal(13, decimal(attempt.maxFeePerGas()));
    if (attempt.replacesAttemptId() == null) {
      statement.setNull(14, Types.OTHER);
    } else {
      statement.setObject(14, attempt.replacesAttemptId());
    }
    nullable(statement, 15, attempt.providerHost());
    nullable(statement, 16, attempt.failureCode());
    statement.setTimestamp(17, Timestamp.from(attempt.createdAt()));
    statement.setTimestamp(18, Timestamp.from(attempt.updatedAt()));
  }

  private static void initializeNonceState(
      Connection connection,
      ChainId chainId,
      EvmAddress signerAddress,
      BigInteger networkPendingNonce,
      Instant now)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            insert into signer_nonce_state (chain_id, signer_address, next_nonce, updated_at)
            values (?, ?, ?, ?)
            on conflict (chain_id, signer_address) do nothing
            """)) {
      statement.setLong(1, chainId.value());
      statement.setString(2, signerAddress.canonical());
      statement.setBigDecimal(3, decimal(networkPendingNonce));
      statement.setTimestamp(4, Timestamp.from(now));
      statement.executeUpdate();
    }
  }

  private static BigInteger lockNonceState(
      Connection connection, ChainId chainId, EvmAddress signerAddress) throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            select next_nonce from signer_nonce_state
             where chain_id = ? and signer_address = ? for update
            """)) {
      statement.setLong(1, chainId.value());
      statement.setString(2, signerAddress.canonical());
      try (ResultSet rows = statement.executeQuery()) {
        if (!rows.next()) {
          throw new IllegalStateException("Nonce state was not initialized");
        }
        return rows.getBigDecimal(1).toBigIntegerExact();
      }
    }
  }

  private static void insertReservation(Connection connection, NonceReservation reservation)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            insert into nonce_reservation
              (id, operation_id, chain_id, signer_address, nonce, created_at)
            values (?, ?, ?, ?, ?, ?)
            """)) {
      statement.setObject(1, reservation.id());
      statement.setObject(2, reservation.operationId());
      statement.setLong(3, reservation.chainId().value());
      statement.setString(4, reservation.signerAddress().canonical());
      statement.setBigDecimal(5, decimal(reservation.nonce()));
      statement.setTimestamp(6, Timestamp.from(reservation.createdAt()));
      statement.executeUpdate();
    }
  }

  private static void updateNonceState(
      Connection connection,
      ChainId chainId,
      EvmAddress signerAddress,
      BigInteger nextNonce,
      Instant now)
      throws SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            update signer_nonce_state set next_nonce = ?, updated_at = ?
             where chain_id = ? and signer_address = ?
            """)) {
      statement.setBigDecimal(1, decimal(nextNonce));
      statement.setTimestamp(2, Timestamp.from(now));
      statement.setLong(3, chainId.value());
      statement.setString(4, signerAddress.canonical());
      statement.executeUpdate();
    }
  }

  private static BigInteger integer(ResultSet rows, String column) throws SQLException {
    return rows.getBigDecimal(column).toBigIntegerExact();
  }

  private static BigDecimal decimal(BigInteger value) {
    return new BigDecimal(value);
  }

  private static void nullable(PreparedStatement statement, int index, String value)
      throws SQLException {
    if (value == null) {
      statement.setNull(index, Types.VARCHAR);
    } else {
      statement.setString(index, value);
    }
  }

  private static IllegalStateException failure(String message, SQLException exception) {
    return new IllegalStateException(message, exception);
  }
}
