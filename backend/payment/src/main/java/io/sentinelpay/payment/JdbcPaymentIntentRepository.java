package io.sentinelpay.payment;

import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.event.PaymentTimelineEventType;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.domain.payment.PaymentStatus;
import io.sentinelpay.domain.payment.PaymentTimelineEntry;
import io.sentinelpay.domain.payment.Token;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

/** PostgreSQL adapter. The merchant-scoped unique constraint is the final idempotency safeguard. */
public final class JdbcPaymentIntentRepository implements PaymentIntentRepository {
  private static final String INSERT_PAYMENT =
      """
      insert into payment_intent (
        id, merchant_id, idempotency_key, request_hash, chain_id, token_address, token_decimals,
        amount_atomic, recipient_address, status, created_at, updated_at)
      values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      on conflict (merchant_id, idempotency_key) do nothing
      """;
  private static final String INSERT_TIMELINE =
      """
      insert into payment_timeline_event (
        id, payment_id, type, occurred_at, actor_type, evidence_ref, payload_version, payload)
      values (?, ?, ?, ?, ?, ?, 1, cast(? as jsonb))
      on conflict (id) do nothing
      """;
  private static final String UPDATE_PAYMENT =
      """
      update payment_intent
         set status = ?, updated_at = ?
       where merchant_id = ? and id = ?
      """;
  private static final String FIND_PAYMENT =
      """
      select id, merchant_id, idempotency_key, request_hash, chain_id, token_address, token_decimals,
             amount_atomic, recipient_address, status, created_at, updated_at
        from payment_intent
       where merchant_id = ? and id = ?
      """;
  private static final String FIND_BY_IDEMPOTENCY_KEY =
      """
      select id, merchant_id, idempotency_key, request_hash, chain_id, token_address, token_decimals,
             amount_atomic, recipient_address, status, created_at, updated_at
        from payment_intent
       where merchant_id = ? and idempotency_key = ?
      """;
  private static final String FIND_TIMELINE =
      """
      select id, type, occurred_at, actor_type, evidence_ref
        from payment_timeline_event
       where payment_id = ?
       order by occurred_at, id
      """;
  private static final String LIST_BY_MERCHANT =
      """
      select id, merchant_id, idempotency_key, request_hash, chain_id, token_address, token_decimals,
             amount_atomic, recipient_address, status, created_at, updated_at
        from payment_intent
       where merchant_id = ?
       order by created_at desc, id
       limit 200
      """;
  private static final String LIST_ALL_FOR_METRICS =
      """
      select id, merchant_id, idempotency_key, request_hash, chain_id, token_address, token_decimals,
             amount_atomic, recipient_address, status, created_at, updated_at
        from payment_intent
      """;

  private final JdbcTransactionManager transactions;

  public JdbcPaymentIntentRepository(DataSource dataSource) {
    this(new JdbcTransactionManager(dataSource));
  }

  public JdbcPaymentIntentRepository(JdbcTransactionManager transactions) {
    this.transactions = java.util.Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public Optional<PaymentIntent> insertIfAbsent(PaymentIntent payment) {
    return transactions.required(
        () ->
            transactions.withConnection(
                connection -> {
        if (insertPayment(connection, payment) == 0) {
                    return findByIdempotencyKey(
                        connection,
                        payment.merchantId().value(),
                        payment.idempotencyKey().value());
        }
        insertTimeline(connection, payment);
        return Optional.empty();
                }));
  }

  @Override
  public Optional<PaymentIntent> findByMerchantIdAndId(String merchantId, UUID id) {
    return transactions.withConnection(connection -> find(connection, FIND_PAYMENT, merchantId, id));
  }

  @Override
  public List<PaymentIntent> findByMerchantId(String merchantId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(LIST_BY_MERCHANT)) {
            statement.setString(1, merchantId);
            return list(connection, statement);
          }
        });
  }

  @Override
  public List<PaymentIntent> listAllForOperationalMetrics() {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(LIST_ALL_FOR_METRICS)) {
            return list(connection, statement);
          }
        });
  }

  private List<PaymentIntent> list(Connection connection, PreparedStatement statement) throws SQLException {
    List<PaymentIntent> payments = new ArrayList<>();
    try (ResultSet resultSet = statement.executeQuery()) {
      while (resultSet.next()) {
        UUID paymentId = resultSet.getObject("id", UUID.class);
        payments.add(
            PaymentIntent.restore(
                new PaymentId(paymentId),
                new MerchantId(resultSet.getString("merchant_id")),
                new IdempotencyKey(resultSet.getString("idempotency_key")),
                new RequestHash(resultSet.getString("request_hash").trim()),
                new ChainId(resultSet.getLong("chain_id")),
                new Token(EvmAddress.parse(resultSet.getString("token_address")), resultSet.getInt("token_decimals")),
                new AtomicAmount(resultSet.getBigDecimal("amount_atomic").toBigIntegerExact().toString()),
                EvmAddress.parse(resultSet.getString("recipient_address")),
                PaymentStatus.valueOf(resultSet.getString("status")),
                resultSet.getTimestamp("created_at").toInstant(),
                resultSet.getTimestamp("updated_at").toInstant(),
                timeline(connection, paymentId)));
      }
    }
    return List.copyOf(payments);
  }

  @Override
  public void save(PaymentIntent payment) {
    transactions.required(
        () ->
            transactions.withConnection(
                connection -> {
        try (PreparedStatement statement = connection.prepareStatement(UPDATE_PAYMENT)) {
          statement.setString(1, payment.status().name());
          statement.setTimestamp(2, Timestamp.from(payment.updatedAt()));
          statement.setString(3, payment.merchantId().value());
          statement.setObject(4, payment.id().value());
          if (statement.executeUpdate() != 1) {
            throw new PaymentPersistenceException(
                "Payment intent was not found for update",
                new IllegalStateException("Payment update affected an unexpected number of rows"));
          }
        }
        insertTimeline(connection, payment);
                  return null;
                }));
  }

  private int insertPayment(Connection connection, PaymentIntent payment) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(INSERT_PAYMENT)) {
      statement.setObject(1, payment.id().value());
      statement.setString(2, payment.merchantId().value());
      statement.setString(3, payment.idempotencyKey().value());
      statement.setString(4, payment.requestHash().value());
      statement.setLong(5, payment.chainId().value());
      statement.setString(6, payment.token().address().canonical());
      statement.setInt(7, payment.token().decimals());
      statement.setBigDecimal(8, new BigDecimal(payment.amount().value()));
      statement.setString(9, payment.recipient().canonical());
      statement.setString(10, payment.status().name());
      statement.setTimestamp(11, Timestamp.from(payment.createdAt()));
      statement.setTimestamp(12, Timestamp.from(payment.updatedAt()));
      return statement.executeUpdate();
    }
  }

  private void insertTimeline(Connection connection, PaymentIntent payment) throws SQLException {
    for (PaymentTimelineEntry entry : payment.timeline()) {
      try (PreparedStatement statement = connection.prepareStatement(INSERT_TIMELINE)) {
        statement.setObject(1, entry.id());
        statement.setObject(2, payment.id().value());
        statement.setString(3, entry.type().name());
        statement.setTimestamp(4, Timestamp.from(entry.occurredAt()));
        statement.setString(5, entry.actorType().name());
        statement.setString(6, entry.evidenceReference());
        statement.setString(7, "{}");
        statement.executeUpdate();
      }
    }
  }

  private Optional<PaymentIntent> findByIdempotencyKey(
      Connection connection, String merchantId, String idempotencyKey) throws SQLException {
    return find(connection, FIND_BY_IDEMPOTENCY_KEY, merchantId, idempotencyKey);
  }

  private Optional<PaymentIntent> find(Connection connection, String sql, String merchantId, Object identifier)
      throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setString(1, merchantId);
      statement.setObject(2, identifier);
      try (ResultSet resultSet = statement.executeQuery()) {
        if (!resultSet.next()) {
          return Optional.empty();
        }
        UUID paymentId = resultSet.getObject("id", UUID.class);
        return Optional.of(
            PaymentIntent.restore(
                new PaymentId(paymentId),
                new MerchantId(resultSet.getString("merchant_id")),
                new IdempotencyKey(resultSet.getString("idempotency_key")),
                new RequestHash(resultSet.getString("request_hash").trim()),
                new ChainId(resultSet.getLong("chain_id")),
                new Token(EvmAddress.parse(resultSet.getString("token_address")), resultSet.getInt("token_decimals")),
                new AtomicAmount(resultSet.getBigDecimal("amount_atomic").toBigIntegerExact().toString()),
                EvmAddress.parse(resultSet.getString("recipient_address")),
                PaymentStatus.valueOf(resultSet.getString("status")),
                resultSet.getTimestamp("created_at").toInstant(),
                resultSet.getTimestamp("updated_at").toInstant(),
                timeline(connection, paymentId)));
      }
    }
  }

  private List<PaymentTimelineEntry> timeline(Connection connection, UUID paymentId) throws SQLException {
    List<PaymentTimelineEntry> timeline = new ArrayList<>();
    try (PreparedStatement statement = connection.prepareStatement(FIND_TIMELINE)) {
      statement.setObject(1, paymentId);
      try (ResultSet resultSet = statement.executeQuery()) {
        while (resultSet.next()) {
          PaymentTimelineEventType type =
              PaymentTimelineEventType.valueOf(resultSet.getString("type"));
          timeline.add(
              new PaymentTimelineEntry(
                  resultSet.getObject("id", UUID.class),
                  type,
                  statusFor(type),
                  resultSet.getTimestamp("occurred_at").toInstant(),
                  ActorType.valueOf(resultSet.getString("actor_type")),
                  resultSet.getString("evidence_ref")));
        }
      }
    }
    return List.copyOf(timeline);
  }

  private static PaymentStatus statusFor(PaymentTimelineEventType type) {
    return switch (type) {
      case PAYMENT_CREATED -> PaymentStatus.CREATED;
      case PAYMENT_SUBMISSION_REQUESTED -> PaymentStatus.SUBMISSION_REQUESTED;
      case TRANSACTION_BROADCAST_UNKNOWN -> PaymentStatus.BROADCAST_UNKNOWN;
      case PAYMENT_SUBMISSION_FAILED -> PaymentStatus.SUBMISSION_FAILED;
      case TRANSACTION_SUBMITTED -> PaymentStatus.SUBMITTED;
      case TRANSACTION_CONFIRMED -> PaymentStatus.CONFIRMED;
      case CHAIN_EVENT_OBSERVED -> PaymentStatus.CONFIRMED;
      case TRANSACTION_REORGED -> PaymentStatus.REORGED;
      case REORG_DETECTED -> PaymentStatus.REORGED;
      case PAYMENT_EXPIRED -> PaymentStatus.EXPIRED;
      case PAYMENT_FINALIZED -> PaymentStatus.FINALIZED;
      case FINALITY_REACHED -> PaymentStatus.FINALIZED;
      case PAYMENT_RECONCILIATION_OPENED -> PaymentStatus.RECONCILIATION_REQUIRED;
      case PAYMENT_RECONCILIATION_RESOLVED, PAYMENT_MANUALLY_RESOLVED ->
          PaymentStatus.MANUALLY_RESOLVED;
    };
  }

}
