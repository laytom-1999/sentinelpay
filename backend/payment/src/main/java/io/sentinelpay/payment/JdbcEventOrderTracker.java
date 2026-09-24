package io.sentinelpay.payment;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

/** Persistent newest-event cursor per aggregate so ordering checks survive worker restarts. */
public final class JdbcEventOrderTracker implements IdempotentEventConsumer.EventOrderTracker {
  private final JdbcTransactionManager transactions;

  public JdbcEventOrderTracker(DataSource dataSource) {
    this(new JdbcTransactionManager(dataSource));
  }

  public JdbcEventOrderTracker(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public boolean isOutOfOrder(UUID aggregateId, Instant occurredAt) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select newest_occurred_at from event_order_cursor where aggregate_id = ?")) {
            statement.setObject(1, aggregateId);
            try (ResultSet resultSet = statement.executeQuery()) {
              return resultSet.next() && occurredAt.isBefore(resultSet.getTimestamp(1).toInstant());
            }
          }
        });
  }

  @Override
  public void observe(UUID aggregateId, Instant occurredAt) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "insert into event_order_cursor (aggregate_id, newest_occurred_at) values (?, ?) "
                      + "on conflict (aggregate_id) do update set newest_occurred_at = "
                      + "greatest(event_order_cursor.newest_occurred_at, excluded.newest_occurred_at)")) {
            statement.setObject(1, aggregateId);
            statement.setTimestamp(2, Timestamp.from(occurredAt));
            statement.executeUpdate();
            return null;
          }
        });
  }
}
