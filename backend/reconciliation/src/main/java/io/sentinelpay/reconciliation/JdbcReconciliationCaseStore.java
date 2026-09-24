package io.sentinelpay.reconciliation;

import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.payment.JdbcTransactionManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

/** PostgreSQL case and append-only action adapter with merchant-scoped reads. */
public final class JdbcReconciliationCaseStore implements ReconciliationCaseStore {
  private static final String SAVE_CASE =
      """
      insert into reconciliation_case (
        id, payment_id, withdrawal_id, merchant_id, reason, status, evidence, opened_by, opened_at, updated_at)
      values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      on conflict (id) do update
        set status = excluded.status, evidence = excluded.evidence, updated_at = excluded.updated_at
      """;
  private static final String CASE_COLUMNS =
      "id, payment_id, withdrawal_id, merchant_id, reason, status, evidence, opened_by, opened_at, updated_at";

  private final JdbcTransactionManager transactions;

  public JdbcReconciliationCaseStore(DataSource dataSource) {
    this(new JdbcTransactionManager(dataSource));
  }

  public JdbcReconciliationCaseStore(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public void save(ReconciliationCase reconciliationCase) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SAVE_CASE)) {
            statement.setObject(1, reconciliationCase.id());
            statement.setObject(
                2,
                reconciliationCase.paymentId() == null
                    ? null
                    : reconciliationCase.paymentId().value());
            statement.setObject(3, reconciliationCase.withdrawalId());
            statement.setString(4, reconciliationCase.merchantId().value());
            statement.setString(5, reconciliationCase.reason().name());
            statement.setString(6, reconciliationCase.status().name());
            statement.setString(7, reconciliationCase.evidence());
            statement.setString(8, reconciliationCase.openedBy());
            statement.setTimestamp(9, Timestamp.from(reconciliationCase.openedAt()));
            statement.setTimestamp(10, Timestamp.from(reconciliationCase.updatedAt()));
            statement.executeUpdate();
            return null;
          }
        });
  }

  @Override
  public Optional<ReconciliationCase> findById(UUID caseId) {
    return find("select " + CASE_COLUMNS + " from reconciliation_case where id = ?", caseId);
  }

  @Override
  public Optional<ReconciliationCase> findOpenByPaymentId(UUID paymentId) {
    return find(
        "select " + CASE_COLUMNS + " from reconciliation_case where payment_id = ? and status <> 'RESOLVED'",
        paymentId);
  }

  @Override
  public Optional<ReconciliationCase> findOpenByWithdrawalId(UUID withdrawalId) {
    return find(
        "select "
            + CASE_COLUMNS
            + " from reconciliation_case where withdrawal_id = ? and status <> 'RESOLVED'",
        withdrawalId);
  }

  @Override
  public List<ReconciliationCase> findByMerchantId(String merchantId) {
    return transactions.withConnection(
        connection -> {
          String sql =
              "select "
                  + CASE_COLUMNS
                  + " from reconciliation_case where merchant_id = ? order by opened_at desc, id";
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, merchantId);
            try (ResultSet resultSet = statement.executeQuery()) {
              List<ReconciliationCase> cases = new ArrayList<>();
              while (resultSet.next()) {
                cases.add(readCase(resultSet));
              }
              return List.copyOf(cases);
            }
          }
        });
  }

  @Override
  public long countOpen() {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
                  connection.prepareStatement(
                      "select count(*) from reconciliation_case where status <> 'RESOLVED'");
              ResultSet resultSet = statement.executeQuery()) {
            resultSet.next();
            return resultSet.getLong(1);
          }
        });
  }

  @Override
  public void appendAction(ReconciliationAction action) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "insert into reconciliation_action "
                      + "(id, case_id, action, operator_id, note, occurred_at) values (?, ?, ?, ?, ?, ?)")) {
            statement.setObject(1, action.id());
            statement.setObject(2, action.caseId());
            statement.setString(3, action.action().name());
            statement.setString(4, action.operatorId());
            statement.setString(5, action.note());
            statement.setTimestamp(6, Timestamp.from(action.occurredAt()));
            statement.executeUpdate();
            return null;
          }
        });
  }

  @Override
  public List<ReconciliationAction> actionsFor(UUID caseId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select id, case_id, action, operator_id, note, occurred_at "
                      + "from reconciliation_action where case_id = ? order by occurred_at, id")) {
            statement.setObject(1, caseId);
            try (ResultSet resultSet = statement.executeQuery()) {
              List<ReconciliationAction> actions = new ArrayList<>();
              while (resultSet.next()) {
                actions.add(
                    new ReconciliationAction(
                        resultSet.getObject("id", UUID.class),
                        resultSet.getObject("case_id", UUID.class),
                        ReconciliationCaseStatus.valueOf(resultSet.getString("action")),
                        resultSet.getString("operator_id"),
                        resultSet.getString("note"),
                        resultSet.getTimestamp("occurred_at").toInstant()));
              }
              return List.copyOf(actions);
            }
          }
        });
  }

  private Optional<ReconciliationCase> find(String sql, UUID identifier) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, identifier);
            try (ResultSet resultSet = statement.executeQuery()) {
              return resultSet.next() ? Optional.of(readCase(resultSet)) : Optional.empty();
            }
          }
        });
  }

  private static ReconciliationCase readCase(ResultSet resultSet) throws java.sql.SQLException {
    return new ReconciliationCase(
        resultSet.getObject("id", UUID.class),
        resultSet.getObject("payment_id", UUID.class) == null
            ? null
            : new PaymentId(resultSet.getObject("payment_id", UUID.class)),
        resultSet.getObject("withdrawal_id", UUID.class),
        new MerchantId(resultSet.getString("merchant_id")),
        ReconciliationReason.valueOf(resultSet.getString("reason")),
        ReconciliationCaseStatus.valueOf(resultSet.getString("status")),
        resultSet.getString("evidence"),
        resultSet.getString("opened_by"),
        resultSet.getTimestamp("opened_at").toInstant(),
        resultSet.getTimestamp("updated_at").toInstant());
  }
}
