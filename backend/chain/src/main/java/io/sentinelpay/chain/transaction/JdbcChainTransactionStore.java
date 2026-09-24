package io.sentinelpay.chain.transaction;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

/** PostgreSQL adapter for chain-transaction evidence; one active transaction per payment. */
public final class JdbcChainTransactionStore implements ChainTransactionStore {
  private static final String INSERT_TRANSACTION =
      """
      insert into chain_transaction (
        id, payment_id, chain_id, tx_hash, signer_address, nonce, status, created_at,
        merchant_id, block_number, block_hash, failure_code, submitted_at, updated_at)
      values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      """;
  private static final String UPDATE_TRANSACTION =
      """
      update chain_transaction
         set tx_hash = ?, signer_address = ?, nonce = ?, status = ?, block_number = ?,
             block_hash = ?, failure_code = ?, updated_at = now()
       where payment_id = ?
      """;
  private static final String SELECT_COLUMNS =
      """
      select payment_id, merchant_id, chain_id, tx_hash, signer_address, nonce, status,
             block_number, block_hash, failure_code, submitted_at
        from chain_transaction
      """;

  private final DataSource dataSource;

  public JdbcChainTransactionStore(DataSource dataSource) {
    this.dataSource = dataSource;
  }

  @Override
  public ChainTransaction recordSubmitted(ChainTransaction transaction) {
    Optional<ChainTransaction> existing = findByPaymentId(transaction.paymentId());
    if (existing.isPresent()) {
      if (existing.get().transactionHash().equals(transaction.transactionHash())) {
        return existing.get();
      }
      throw new IllegalStateException("Payment already has a different submitted transaction");
    }
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(INSERT_TRANSACTION)) {
      statement.setObject(1, UUID.randomUUID());
      bindTransaction(statement, transaction, 2);
      statement.execute();
      return transaction;
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to persist chain transaction evidence", exception);
    }
  }

  @Override
  public Optional<ChainTransaction> findByPaymentId(PaymentId paymentId) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(SELECT_COLUMNS + " where payment_id = ?")) {
      statement.setObject(1, paymentId.value());
      return readOne(statement);
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to read chain transaction evidence", exception);
    }
  }

  @Override
  public List<ChainTransaction> findByMerchantId(String merchantId) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                SELECT_COLUMNS + " where merchant_id = ? order by submitted_at desc")) {
      statement.setString(1, merchantId);
      return readAll(statement);
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to list chain transactions", exception);
    }
  }

  @Override
  public List<ChainTransaction> findByChainIdAndBlockHash(ChainId chainId, String blockHash) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(SELECT_COLUMNS + " where chain_id = ? and block_hash = ?")) {
      statement.setLong(1, chainId.value());
      statement.setString(2, blockHash);
      return readAll(statement);
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to search chain transactions by block", exception);
    }
  }

  @Override
  public void save(ChainTransaction transaction) {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement = connection.prepareStatement(UPDATE_TRANSACTION)) {
      statement.setString(1, transaction.transactionHash().value());
      statement.setString(2, transaction.signerAddress().canonical());
      statement.setBigDecimal(3, new BigDecimal(transaction.nonce()));
      statement.setString(4, transaction.status().name());
      if (transaction.blockNumber() == null) {
        statement.setNull(5, Types.NUMERIC);
      } else {
        statement.setBigDecimal(5, new BigDecimal(transaction.blockNumber()));
      }
      if (transaction.blockHash() == null) {
        statement.setNull(6, Types.VARCHAR);
      } else {
        statement.setString(6, transaction.blockHash());
      }
      if (transaction.failureCode() == null) {
        statement.setNull(7, Types.VARCHAR);
      } else {
        statement.setString(7, transaction.failureCode());
      }
      statement.setObject(8, transaction.paymentId().value());
      if (statement.executeUpdate() == 0) {
        recordSubmitted(transaction);
      }
    } catch (SQLException exception) {
      throw new IllegalStateException("Unable to update chain transaction evidence", exception);
    }
  }

  private static void bindTransaction(PreparedStatement statement, ChainTransaction transaction, int start)
      throws SQLException {
    int index = start;
    statement.setObject(index++, transaction.paymentId().value());
    statement.setLong(index++, transaction.chainId().value());
    statement.setString(index++, transaction.transactionHash().value());
    statement.setString(index++, transaction.signerAddress().canonical());
    statement.setBigDecimal(index++, new BigDecimal(transaction.nonce()));
    statement.setString(index++, transaction.status().name());
    statement.setTimestamp(index++, Timestamp.from(transaction.submittedAt()));
    statement.setString(index++, transaction.merchantId().value());
    if (transaction.blockNumber() == null) {
      statement.setNull(index++, Types.NUMERIC);
    } else {
      statement.setBigDecimal(index++, new BigDecimal(transaction.blockNumber()));
    }
    if (transaction.blockHash() == null) {
      statement.setNull(index++, Types.VARCHAR);
    } else {
      statement.setString(index++, transaction.blockHash());
    }
    if (transaction.failureCode() == null) {
      statement.setNull(index++, Types.VARCHAR);
    } else {
      statement.setString(index++, transaction.failureCode());
    }
    statement.setTimestamp(index++, Timestamp.from(transaction.submittedAt()));
    statement.setTimestamp(index, Timestamp.from(transaction.submittedAt()));
  }

  private static Optional<ChainTransaction> readOne(PreparedStatement statement) throws SQLException {
    List<ChainTransaction> rows = readAll(statement);
    return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
  }

  private static List<ChainTransaction> readAll(PreparedStatement statement) throws SQLException {
    List<ChainTransaction> transactions = new ArrayList<>();
    try (ResultSet resultSet = statement.executeQuery()) {
      while (resultSet.next()) {
        BigDecimal blockNumber = resultSet.getBigDecimal("block_number");
        transactions.add(
            new ChainTransaction(
                new PaymentId(resultSet.getObject("payment_id", UUID.class)),
                new MerchantId(resultSet.getString("merchant_id")),
                new ChainId(resultSet.getLong("chain_id")),
                new io.sentinelpay.chain.gateway.TransactionHash(resultSet.getString("tx_hash")),
                EvmAddress.parse(resultSet.getString("signer_address")),
                resultSet.getBigDecimal("nonce").toBigIntegerExact(),
                ChainTransactionStatus.valueOf(resultSet.getString("status")),
                resultSet.getTimestamp("submitted_at").toInstant(),
                blockNumber == null ? null : blockNumber.toBigIntegerExact(),
                resultSet.getString("block_hash"),
                resultSet.getString("failure_code")));
      }
    }
    return List.copyOf(transactions);
  }
}
