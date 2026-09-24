package io.sentinelpay.funds;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.payment.JdbcTransactionManager;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** PostgreSQL withdrawal adapter with cross-JVM merchant-asset balance serialization. */
public final class JdbcWithdrawalStore implements WithdrawalStore {
  private static final String COLUMNS =
      "id, merchant_id, idempotency_key, request_hash, asset_id, chain_id, "
          + "destination_address, amount_atomic, status, freeze_journal_id, release_journal_id, "
          + "settlement_journal_id, reorg_journal_id, operation_id, tx_hash, "
          + "receipt_block_number, receipt_block_hash, reconciliation_case_id, failure_code, "
          + "created_at, updated_at";
  private static final String INSERT =
      "insert into erc20_withdrawal (" + COLUMNS + ") values ("
          + "?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
          + "on conflict (merchant_id, idempotency_key) do nothing";
  private static final String UPDATE =
      "update erc20_withdrawal set status = ?, freeze_journal_id = ?, release_journal_id = ?, "
          + "settlement_journal_id = ?, reorg_journal_id = ?, operation_id = ?, tx_hash = ?, "
          + "receipt_block_number = ?, receipt_block_hash = ?, reconciliation_case_id = ?, "
          + "failure_code = ?, updated_at = ? where id = ?";
  private static final String INSERT_TIMELINE =
      "insert into withdrawal_timeline_event "
          + "(id, withdrawal_id, status, evidence, occurred_at) values (?, ?, ?, ?, ?) "
          + "on conflict (id) do nothing";

  private final JdbcTransactionManager transactions;

  public JdbcWithdrawalStore(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public Optional<Withdrawal> insertIfAbsent(Withdrawal withdrawal) {
    return transactions.required(
        () ->
            transactions.withConnection(
                connection -> {
                  try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
                    bindInsert(statement, withdrawal);
                    if (statement.executeUpdate() == 1) {
                      insertTimeline(withdrawal);
                      return Optional.empty();
                    }
                  }
                  return findByIdempotencyKey(
                      withdrawal.merchantId(), withdrawal.idempotencyKey());
                }));
  }

  @Override
  public Optional<Withdrawal> find(UUID withdrawalId) {
    return find("select " + COLUMNS + " from erc20_withdrawal where id = ?", withdrawalId);
  }

  @Override
  public Optional<Withdrawal> findForUpdate(UUID withdrawalId) {
    return find(
        "select " + COLUMNS + " from erc20_withdrawal where id = ? for update",
        withdrawalId);
  }

  @Override
  public Optional<Withdrawal> findByIdempotencyKey(
      MerchantId merchantId, IdempotencyKey idempotencyKey) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select "
                      + COLUMNS
                      + " from erc20_withdrawal where merchant_id = ? and idempotency_key = ?")) {
            statement.setString(1, merchantId.value());
            statement.setString(2, idempotencyKey.value());
            return readOne(statement);
          }
        });
  }

  @Override
  public List<Withdrawal> findByMerchant(MerchantId merchantId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select "
                      + COLUMNS
                      + " from erc20_withdrawal where merchant_id = ? "
                      + "order by created_at desc, id limit 200")) {
            statement.setString(1, merchantId.value());
            return readMany(statement);
          }
        });
  }

  @Override
  public List<Withdrawal> findTrackable() {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select "
                      + COLUMNS
                      + " from erc20_withdrawal where status in "
                      + "('SUBMISSION_PENDING', 'BROADCAST_UNKNOWN', 'CONFIRMING') "
                      + "order by updated_at, id limit 200")) {
            return readMany(statement);
          }
        });
  }

  @Override
  public List<Withdrawal> findByReceiptBlockHashes(
      ChainId chainId, Set<String> blockHashes) {
    if (blockHashes.isEmpty()) {
      return List.of();
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(blockHashes.size(), "?"));
    String sql =
        "select "
            + COLUMNS
            + " from erc20_withdrawal where chain_id = ? and receipt_block_hash in ("
            + placeholders
            + ")";
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, chainId.value());
            int index = 2;
            for (String hash : blockHashes) {
              statement.setString(index++, hash.toLowerCase(Locale.ROOT));
            }
            return readMany(statement);
          }
        });
  }

  @Override
  public void save(Withdrawal withdrawal) {
    transactions.required(
        () -> {
          transactions.withConnection(
              connection -> {
                try (PreparedStatement statement = connection.prepareStatement(UPDATE)) {
                  statement.setString(1, withdrawal.status().name());
                  statement.setObject(2, withdrawal.freezeJournalId());
                  statement.setObject(3, withdrawal.releaseJournalId());
                  statement.setObject(4, withdrawal.settlementJournalId());
                  statement.setObject(5, withdrawal.reorgJournalId());
                  statement.setObject(6, withdrawal.operationId());
                  statement.setString(
                      7,
                      withdrawal.transactionHash() == null
                          ? null
                          : withdrawal.transactionHash().value());
                  statement.setBigDecimal(
                      8,
                      withdrawal.receiptBlockNumber() == null
                          ? null
                          : new BigDecimal(withdrawal.receiptBlockNumber()));
                  statement.setString(9, withdrawal.receiptBlockHash());
                  statement.setObject(10, withdrawal.reconciliationCaseId());
                  statement.setString(11, withdrawal.failureCode());
                  statement.setTimestamp(12, Timestamp.from(withdrawal.updatedAt()));
                  statement.setObject(13, withdrawal.id());
                  if (statement.executeUpdate() != 1) {
                    throw new IllegalStateException("Cannot update an unknown withdrawal");
                  }
                }
                return null;
              });
          insertTimeline(withdrawal);
        });
  }

  @Override
  public <T> T withBalanceLock(
      MerchantId merchantId, UUID assetId, Supplier<T> work) {
    return transactions.required(
        () -> {
          transactions.withConnection(
              connection -> {
                try (PreparedStatement statement =
                    connection.prepareStatement(
                        "insert into withdrawal_balance_lock (merchant_id, asset_id) "
                            + "values (?, ?) on conflict do nothing")) {
                  statement.setString(1, merchantId.value());
                  statement.setObject(2, assetId);
                  statement.executeUpdate();
                }
                try (PreparedStatement statement =
                    connection.prepareStatement(
                        "select merchant_id from withdrawal_balance_lock "
                            + "where merchant_id = ? and asset_id = ? for update")) {
                  statement.setString(1, merchantId.value());
                  statement.setObject(2, assetId);
                  try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) {
                      throw new IllegalStateException("Unable to acquire withdrawal balance lock");
                    }
                  }
                }
                return null;
              });
          return work.get();
        });
  }

  @Override
  public long countByStatus(WithdrawalStatus status) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select count(*) from erc20_withdrawal where status = ?")) {
            statement.setString(1, status.name());
            try (ResultSet rows = statement.executeQuery()) {
              rows.next();
              return rows.getLong(1);
            }
          }
        });
  }

  private Optional<Withdrawal> find(String sql, UUID id) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            return readOne(statement);
          }
        });
  }

  private Optional<Withdrawal> readOne(PreparedStatement statement) throws java.sql.SQLException {
    try (ResultSet rows = statement.executeQuery()) {
      return rows.next() ? Optional.of(read(rows)) : Optional.empty();
    }
  }

  private List<Withdrawal> readMany(PreparedStatement statement) throws java.sql.SQLException {
    try (ResultSet rows = statement.executeQuery()) {
      List<Withdrawal> result = new ArrayList<>();
      while (rows.next()) {
        result.add(read(rows));
      }
      return List.copyOf(result);
    }
  }

  private Withdrawal read(ResultSet rows) throws java.sql.SQLException {
    UUID id = rows.getObject("id", UUID.class);
    String txHash = rows.getString("tx_hash");
    BigDecimal blockNumber = rows.getBigDecimal("receipt_block_number");
    return new Withdrawal(
        id,
        new MerchantId(rows.getString("merchant_id")),
        new IdempotencyKey(rows.getString("idempotency_key")),
        new RequestHash(rows.getString("request_hash").trim()),
        rows.getObject("asset_id", UUID.class),
        new ChainId(rows.getLong("chain_id")),
        EvmAddress.parse(rows.getString("destination_address")),
        AtomicAmount.of(rows.getBigDecimal("amount_atomic").toBigIntegerExact()),
        WithdrawalStatus.valueOf(rows.getString("status")),
        rows.getObject("freeze_journal_id", UUID.class),
        rows.getObject("release_journal_id", UUID.class),
        rows.getObject("settlement_journal_id", UUID.class),
        rows.getObject("reorg_journal_id", UUID.class),
        rows.getObject("operation_id", UUID.class),
        txHash == null ? null : new TransactionHash(txHash),
        blockNumber == null ? null : blockNumber.toBigIntegerExact(),
        rows.getString("receipt_block_hash"),
        rows.getObject("reconciliation_case_id", UUID.class),
        rows.getString("failure_code"),
        rows.getTimestamp("created_at").toInstant(),
        rows.getTimestamp("updated_at").toInstant(),
        timeline(id));
  }

  private List<WithdrawalTimelineEntry> timeline(UUID withdrawalId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select id, status, evidence, occurred_at from withdrawal_timeline_event "
                      + "where withdrawal_id = ? order by occurred_at, id")) {
            statement.setObject(1, withdrawalId);
            try (ResultSet rows = statement.executeQuery()) {
              List<WithdrawalTimelineEntry> result = new ArrayList<>();
              while (rows.next()) {
                result.add(
                    new WithdrawalTimelineEntry(
                        rows.getObject("id", UUID.class),
                        WithdrawalStatus.valueOf(rows.getString("status")),
                        rows.getTimestamp("occurred_at").toInstant(),
                        rows.getString("evidence")));
              }
              return List.copyOf(result);
            }
          }
        });
  }

  private void insertTimeline(Withdrawal withdrawal) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(INSERT_TIMELINE)) {
            for (WithdrawalTimelineEntry entry : withdrawal.timeline()) {
              statement.setObject(1, entry.id());
              statement.setObject(2, withdrawal.id());
              statement.setString(3, entry.status().name());
              statement.setString(4, entry.evidence());
              statement.setTimestamp(5, Timestamp.from(entry.occurredAt()));
              statement.addBatch();
            }
            statement.executeBatch();
          }
          return null;
        });
  }

  private static void bindInsert(PreparedStatement statement, Withdrawal withdrawal)
      throws java.sql.SQLException {
    statement.setObject(1, withdrawal.id());
    statement.setString(2, withdrawal.merchantId().value());
    statement.setString(3, withdrawal.idempotencyKey().value());
    statement.setString(4, withdrawal.requestHash().value());
    statement.setObject(5, withdrawal.assetId());
    statement.setLong(6, withdrawal.chainId().value());
    statement.setString(7, withdrawal.destination().canonical());
    statement.setBigDecimal(8, new BigDecimal(withdrawal.amount().asBigInteger()));
    statement.setString(9, withdrawal.status().name());
    statement.setObject(10, withdrawal.freezeJournalId());
    statement.setObject(11, withdrawal.releaseJournalId());
    statement.setObject(12, withdrawal.settlementJournalId());
    statement.setObject(13, withdrawal.reorgJournalId());
    statement.setObject(14, withdrawal.operationId());
    statement.setString(15, null);
    statement.setBigDecimal(16, null);
    statement.setString(17, null);
    statement.setObject(18, withdrawal.reconciliationCaseId());
    statement.setString(19, withdrawal.failureCode());
    statement.setTimestamp(20, Timestamp.from(withdrawal.createdAt()));
    statement.setTimestamp(21, Timestamp.from(withdrawal.updatedAt()));
  }
}
