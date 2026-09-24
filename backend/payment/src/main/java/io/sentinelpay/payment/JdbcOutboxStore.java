package io.sentinelpay.payment;

import io.sentinelpay.domain.event.OutboxEventType;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

/** PostgreSQL outbox with atomic append and lease-based {@code skip locked} polling claims. */
public final class JdbcOutboxStore implements OutboxStore {
  private static final String INSERT =
      """
      insert into outbox_event (
        id, aggregate_type, aggregate_id, event_type, schema_version, payload, payload_canonical,
        created_at, published_at)
      values (?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?)
      """;
  private static final String CLAIM =
      """
      with candidates as (
        select id
          from outbox_event
         where published_at is null
           and (claimed_at is null or claimed_at < current_timestamp - interval '1 minute')
         order by created_at, id
         for update skip locked
         limit ?
      )
      update outbox_event event
         set claimed_at = current_timestamp
        from candidates
       where event.id = candidates.id
      returning event.id, event.aggregate_type, event.aggregate_id, event.event_type,
                event.schema_version, event.payload_canonical, event.created_at, event.published_at
      """;
  private static final String MARK_PUBLISHED =
      "update outbox_event set published_at = ?, claimed_at = null where id = ? and published_at is null";
  private static final String RELEASE =
      "update outbox_event set claimed_at = null where id = ? and published_at is null";
  private static final String COUNT = "select count(*) from outbox_event where published_at is null";

  private final JdbcTransactionManager transactions;

  public JdbcOutboxStore(DataSource dataSource) {
    this(new JdbcTransactionManager(dataSource));
  }

  public JdbcOutboxStore(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public void append(OutboxRecord record) {
    Objects.requireNonNull(record, "Outbox record must not be null");
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
            statement.setObject(1, record.id());
            statement.setString(2, record.aggregateType());
            statement.setObject(3, record.aggregateId());
            statement.setString(4, record.eventType().wireName());
            statement.setInt(5, record.schemaVersion());
            statement.setString(6, record.payloadJson());
            statement.setString(7, record.payloadJson());
            statement.setTimestamp(8, Timestamp.from(record.createdAt()));
            statement.setTimestamp(
                9, record.publishedAt() == null ? null : Timestamp.from(record.publishedAt()));
            statement.executeUpdate();
            return null;
          }
        });
  }

  @Override
  public List<OutboxRecord> claimUnpublished(int limit) {
    if (limit <= 0) {
      throw new IllegalArgumentException("Claim limit must be positive");
    }
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(CLAIM)) {
            statement.setInt(1, limit);
            try (ResultSet resultSet = statement.executeQuery()) {
              List<OutboxRecord> records = new ArrayList<>();
              while (resultSet.next()) {
                Timestamp published = resultSet.getTimestamp("published_at");
                records.add(
                    new OutboxRecord(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getString("aggregate_type"),
                        resultSet.getObject("aggregate_id", UUID.class),
                        eventType(resultSet.getString("event_type")),
                        resultSet.getInt("schema_version"),
                        resultSet.getString("payload_canonical"),
                        resultSet.getTimestamp("created_at").toInstant(),
                        published == null ? null : published.toInstant()));
              }
              return List.copyOf(records);
            }
          }
        });
  }

  @Override
  public void markPublished(UUID recordId, Instant publishedAt) {
    Objects.requireNonNull(publishedAt, "Published time must not be null");
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(MARK_PUBLISHED)) {
            statement.setTimestamp(1, Timestamp.from(publishedAt));
            statement.setObject(2, recordId);
            requireSingleUpdate(statement, recordId);
            return null;
          }
        });
  }

  @Override
  public void releaseClaim(UUID recordId) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(RELEASE)) {
            statement.setObject(1, recordId);
            requireSingleUpdate(statement, recordId);
            return null;
          }
        });
  }

  @Override
  public long unpublishedCount() {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(COUNT);
              ResultSet resultSet = statement.executeQuery()) {
            resultSet.next();
            return resultSet.getLong(1);
          }
        });
  }

  private static void requireSingleUpdate(PreparedStatement statement, UUID recordId)
      throws java.sql.SQLException {
    Objects.requireNonNull(recordId, "Outbox record ID must not be null");
    if (statement.executeUpdate() != 1) {
      throw new IllegalStateException("Outbox record was not available for update: " + recordId);
    }
  }

  private static OutboxEventType eventType(String wireName) {
    return Arrays.stream(OutboxEventType.values())
        .filter(type -> type.wireName().equals(wireName))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("Unknown outbox event type: " + wireName));
  }
}
