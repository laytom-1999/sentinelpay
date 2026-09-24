package io.sentinelpay.payment;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

/** PostgreSQL idempotency ledger with an atomic first-delivery claim. */
public final class JdbcProcessedEventStore implements ProcessedEventStore {
  private final JdbcTransactionManager transactions;

  public JdbcProcessedEventStore(DataSource dataSource) {
    this(new JdbcTransactionManager(dataSource));
  }

  public JdbcProcessedEventStore(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public Optional<String> outcomeFor(UUID eventId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement("select outcome from processed_event where event_id = ?")) {
            statement.setObject(1, eventId);
            try (ResultSet resultSet = statement.executeQuery()) {
              return resultSet.next()
                  ? Optional.of(resultSet.getString("outcome"))
                  : Optional.empty();
            }
          }
        });
  }

  @Override
  public boolean claim(UUID eventId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "insert into processed_event (event_id, outcome) values (?, 'PROCESSING') "
                      + "on conflict (event_id) do nothing")) {
            statement.setObject(1, eventId);
            return statement.executeUpdate() == 1;
          }
        });
  }

  @Override
  public void complete(UUID eventId, String outcome) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "update processed_event set outcome = ?, processed_at = current_timestamp "
                      + "where event_id = ? and outcome = 'PROCESSING'")) {
            statement.setString(1, outcome);
            statement.setObject(2, eventId);
            if (statement.executeUpdate() != 1) {
              throw new IllegalStateException("Processed event was not claimed: " + eventId);
            }
            return null;
          }
        });
  }

  @Override
  public void release(UUID eventId) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "delete from processed_event where event_id = ? and outcome = 'PROCESSING'")) {
            statement.setObject(1, eventId);
            statement.executeUpdate();
            return null;
          }
        });
  }

  @Override
  public void recordDuplicate(UUID eventId) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "insert into event_delivery_audit (event_id, outcome) values (?, 'DUPLICATE_SKIPPED')")) {
            statement.setObject(1, eventId);
            statement.executeUpdate();
            return null;
          }
        });
  }

  @Override
  public long countByOutcome(String outcome) {
    return transactions.withConnection(
        connection -> {
          String table = "DUPLICATE_SKIPPED".equals(outcome) ? "event_delivery_audit" : "processed_event";
          try (PreparedStatement statement =
              connection.prepareStatement("select count(*) from " + table + " where outcome = ?")) {
            statement.setString(1, outcome);
            try (ResultSet resultSet = statement.executeQuery()) {
              resultSet.next();
              return resultSet.getLong(1);
            }
          }
        });
  }
}
