package io.sentinelpay.payment;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.function.Supplier;
import javax.sql.DataSource;

/**
 * Small JDBC unit-of-work implementation shared by payment, outbox, and reconciliation adapters.
 * Nested work joins the current thread's connection so state changes and their outbox rows commit
 * or roll back together.
 */
public final class JdbcTransactionManager implements TransactionRunner {
  private final DataSource dataSource;
  private final ThreadLocal<Connection> currentConnection = new ThreadLocal<>();

  public JdbcTransactionManager(DataSource dataSource) {
    this.dataSource = Objects.requireNonNull(dataSource, "Data source must not be null");
  }

  @Override
  public <T> T required(Supplier<T> work) {
    Objects.requireNonNull(work, "Transactional work must not be null");
    if (currentConnection.get() != null) {
      return work.get();
    }
    try (Connection connection = dataSource.getConnection()) {
      connection.setAutoCommit(false);
      currentConnection.set(connection);
      try {
        T result = work.get();
        connection.commit();
        return result;
      } catch (RuntimeException | Error failure) {
        rollback(connection, failure);
        throw failure;
      } finally {
        currentConnection.remove();
      }
    } catch (SQLException exception) {
      throw new JdbcTransactionException("Unable to complete JDBC transaction", exception);
    }
  }

  public <T> T withConnection(JdbcWork<T> work) {
    Objects.requireNonNull(work, "JDBC work must not be null");
    Connection active = currentConnection.get();
    if (active != null) {
      return apply(work, active);
    }
    try (Connection connection = dataSource.getConnection()) {
      return apply(work, connection);
    } catch (SQLException exception) {
      throw new JdbcTransactionException("Unable to acquire JDBC connection", exception);
    }
  }

  private static <T> T apply(JdbcWork<T> work, Connection connection) {
    try {
      return work.apply(connection);
    } catch (SQLException exception) {
      throw new JdbcTransactionException("JDBC operation failed", exception);
    }
  }

  private static void rollback(Connection connection, Throwable original) {
    try {
      connection.rollback();
    } catch (SQLException rollbackFailure) {
      original.addSuppressed(rollbackFailure);
    }
  }

  @FunctionalInterface
  public interface JdbcWork<T> {
    T apply(Connection connection) throws SQLException;
  }
}
