package io.sentinelpay.funds;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.ChainEventKey;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.payment.JdbcTransactionManager;
import java.math.BigDecimal;
import java.math.BigInteger;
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

/** PostgreSQL deposits and ledger with row locking, unique business keys, and derived balances. */
public final class JdbcFundsStore implements FundsStore {
  private static final String DEPOSIT_COLUMNS =
      """
      id, business_key, merchant_id, wallet_reference, asset_id, chain_id, tx_hash,
      log_index, sender_address, recipient_address, amount_atomic, block_number, block_hash,
      status, credit_journal_id, reversal_journal_id, detected_at, updated_at
      """;
  private static final String INSERT_DEPOSIT =
      """
      insert into erc20_deposit (
        id, business_key, merchant_id, wallet_reference, asset_id, chain_id, tx_hash,
        log_index, sender_address, recipient_address, amount_atomic, block_number, block_hash,
        status, credit_journal_id, reversal_journal_id, detected_at, updated_at)
      values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      on conflict (chain_id, tx_hash, log_index) do nothing
      """;
  private static final String SELECT_DEPOSIT =
      "select " + DEPOSIT_COLUMNS + " from erc20_deposit where id = ?";
  private static final String SELECT_DEPOSIT_FOR_UPDATE = SELECT_DEPOSIT + " for update";
  private static final String SELECT_MERCHANT_DEPOSITS =
      "select "
          + DEPOSIT_COLUMNS
          + " from erc20_deposit where merchant_id = ? order by detected_at desc, id";
  private static final String SELECT_PENDING_DEPOSITS =
      "select "
          + DEPOSIT_COLUMNS
          + " from erc20_deposit where chain_id = ? and status in ('DETECTED', 'CONFIRMING')"
          + " and block_number <= ? order by block_number, log_index";
  private static final String UPDATE_DEPOSIT =
      """
      update erc20_deposit
         set status = ?, credit_journal_id = ?, reversal_journal_id = ?, updated_at = ?
       where id = ?
      """;
  private static final String INSERT_JOURNAL =
      """
      insert into ledger_journal (
        id, merchant_id, asset_id, journal_type, business_key, original_journal_id, created_at)
      values (?, ?, ?, ?, ?, ?, ?)
      """;
  private static final String INSERT_ENTRY =
      """
      insert into ledger_entry (
        id, journal_id, asset_id, account_type, merchant_id, direction, amount_atomic, created_at)
      values (?, ?, ?, ?, ?, ?, ?, ?)
      """;
  private static final String SELECT_JOURNAL =
      "select * from ledger_journal where id = ?";
  private static final String SELECT_MERCHANT_JOURNALS =
      "select id from ledger_journal where merchant_id = ? order by created_at desc, id";
  private static final String SELECT_ENTRIES =
      "select * from ledger_entry where journal_id = ? order by created_at, id";
  private static final String SELECT_BALANCE =
      """
      select
        coalesce(sum(case when account_type = 'MERCHANT_AVAILABLE'
                           then case when direction = 'CREDIT' then amount_atomic else -amount_atomic end
                           else 0 end), 0) as available,
        coalesce(sum(case when account_type = 'MERCHANT_FROZEN'
                           then case when direction = 'CREDIT' then amount_atomic else -amount_atomic end
                           else 0 end), 0) as frozen
        from ledger_entry
       where merchant_id = ? and asset_id = ?
      """;

  private final JdbcTransactionManager transactions;

  public JdbcFundsStore(JdbcTransactionManager transactions) {
    this.transactions = Objects.requireNonNull(transactions, "Transaction manager must not be null");
  }

  @Override
  public boolean recordDepositIfAbsent(Deposit deposit) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(INSERT_DEPOSIT)) {
            bindDeposit(statement, deposit);
            return statement.executeUpdate() == 1;
          }
        });
  }

  @Override
  public Optional<Deposit> findDeposit(UUID depositId) {
    return selectDeposit(SELECT_DEPOSIT, depositId);
  }

  @Override
  public Optional<Deposit> findDepositForUpdate(UUID depositId) {
    return selectDeposit(SELECT_DEPOSIT_FOR_UPDATE, depositId);
  }

  @Override
  public List<Deposit> findDepositsByMerchant(MerchantId merchantId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_MERCHANT_DEPOSITS)) {
            statement.setString(1, merchantId.value());
            return readDeposits(statement);
          }
        });
  }

  @Override
  public List<Deposit> findPendingDeposits(
      ChainId chainId, BigInteger maximumBlockNumber) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_PENDING_DEPOSITS)) {
            statement.setLong(1, chainId.value());
            statement.setBigDecimal(2, new BigDecimal(maximumBlockNumber));
            return readDeposits(statement);
          }
        });
  }

  @Override
  public List<Deposit> findDepositsByBlockHashes(
      ChainId chainId, Set<String> blockHashes) {
    if (blockHashes.isEmpty()) {
      return List.of();
    }
    String placeholders = String.join(",", java.util.Collections.nCopies(blockHashes.size(), "?"));
    String sql =
        "select "
            + DEPOSIT_COLUMNS
            + " from erc20_deposit where chain_id = ? and block_hash in ("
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
            return readDeposits(statement);
          }
        });
  }

  @Override
  public void saveDeposit(Deposit deposit) {
    transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(UPDATE_DEPOSIT)) {
            statement.setString(1, deposit.status().name());
            statement.setObject(2, deposit.creditJournalId());
            statement.setObject(3, deposit.reversalJournalId());
            statement.setTimestamp(4, Timestamp.from(deposit.updatedAt()));
            statement.setObject(5, deposit.id());
            if (statement.executeUpdate() != 1) {
              throw new IllegalStateException("Cannot update an unknown deposit");
            }
            return null;
          }
        });
  }

  @Override
  public void appendJournal(LedgerJournal journal) {
    transactions.required(
        () -> {
          transactions.withConnection(
              connection -> {
                try (PreparedStatement statement = connection.prepareStatement(INSERT_JOURNAL)) {
                  statement.setObject(1, journal.id());
                  statement.setString(2, journal.merchantId().value());
                  statement.setObject(3, journal.assetId());
                  statement.setString(4, journal.type().name());
                  statement.setString(5, journal.businessKey());
                  statement.setObject(6, journal.originalJournalId());
                  statement.setTimestamp(7, Timestamp.from(journal.createdAt()));
                  statement.executeUpdate();
                }
                try (PreparedStatement statement = connection.prepareStatement(INSERT_ENTRY)) {
                  for (LedgerEntry entry : journal.entries()) {
                    statement.setObject(1, entry.id());
                    statement.setObject(2, entry.journalId());
                    statement.setObject(3, entry.assetId());
                    statement.setString(4, entry.accountType().name());
                    statement.setString(
                        5, entry.merchantId() == null ? null : entry.merchantId().value());
                    statement.setString(6, entry.direction().name());
                    statement.setBigDecimal(7, new BigDecimal(entry.amount().asBigInteger()));
                    statement.setTimestamp(8, Timestamp.from(entry.createdAt()));
                    statement.addBatch();
                  }
                  statement.executeBatch();
                }
                return null;
              });
        });
  }

  @Override
  public Optional<LedgerJournal> findJournal(UUID journalId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_JOURNAL)) {
            statement.setObject(1, journalId);
            try (ResultSet rows = statement.executeQuery()) {
              return rows.next()
                  ? Optional.of(readJournal(rows, findEntries(journalId)))
                  : Optional.empty();
            }
          }
        });
  }

  @Override
  public List<LedgerJournal> findJournalsByMerchant(MerchantId merchantId) {
    return transactions.withConnection(
        connection -> {
          List<UUID> journalIds = new ArrayList<>();
          try (PreparedStatement statement = connection.prepareStatement(SELECT_MERCHANT_JOURNALS)) {
            statement.setString(1, merchantId.value());
            try (ResultSet rows = statement.executeQuery()) {
              while (rows.next()) {
                journalIds.add(rows.getObject("id", UUID.class));
              }
            }
          }
          List<LedgerJournal> journals = new ArrayList<>();
          for (UUID journalId : journalIds) {
            findJournal(journalId).ifPresent(journals::add);
          }
          return List.copyOf(journals);
        });
  }

  @Override
  public List<LedgerEntry> findEntries(UUID journalId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_ENTRIES)) {
            statement.setObject(1, journalId);
            try (ResultSet rows = statement.executeQuery()) {
              List<LedgerEntry> entries = new ArrayList<>();
              while (rows.next()) {
                String merchant = rows.getString("merchant_id");
                entries.add(
                    new LedgerEntry(
                        rows.getObject("id", UUID.class),
                        rows.getObject("journal_id", UUID.class),
                        rows.getObject("asset_id", UUID.class),
                        LedgerAccountType.valueOf(rows.getString("account_type")),
                        merchant == null ? null : new MerchantId(merchant),
                        LedgerDirection.valueOf(rows.getString("direction")),
                        AtomicAmount.of(
                            rows.getBigDecimal("amount_atomic").toBigIntegerExact()),
                        rows.getTimestamp("created_at").toInstant()));
              }
              return List.copyOf(entries);
            }
          }
        });
  }

  @Override
  public AssetBalance balance(MerchantId merchantId, UUID assetId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(SELECT_BALANCE)) {
            statement.setString(1, merchantId.value());
            statement.setObject(2, assetId);
            try (ResultSet rows = statement.executeQuery()) {
              rows.next();
              BigInteger available = rows.getBigDecimal("available").toBigIntegerExact();
              BigInteger frozen = rows.getBigDecimal("frozen").toBigIntegerExact();
              if (available.signum() < 0 || frozen.signum() < 0) {
                throw new IllegalStateException(
                    "Ledger projection produced a negative merchant balance");
              }
              return new AssetBalance(
                  merchantId,
                  assetId,
                  AtomicAmount.of(available),
                  AtomicAmount.of(frozen));
            }
          }
        });
  }

  @Override
  public BigInteger totalBalance(LedgerAccountType accountType) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement =
              connection.prepareStatement(
                  "select coalesce(sum(case when direction = 'CREDIT' then amount_atomic "
                      + "else -amount_atomic end), 0) from ledger_entry where account_type = ?")) {
            statement.setString(1, accountType.name());
            try (ResultSet rows = statement.executeQuery()) {
              rows.next();
              return rows.getBigDecimal(1).toBigIntegerExact();
            }
          }
        });
  }

  private Optional<Deposit> selectDeposit(String sql, UUID depositId) {
    return transactions.withConnection(
        connection -> {
          try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, depositId);
            try (ResultSet rows = statement.executeQuery()) {
              return rows.next() ? Optional.of(readDeposit(rows)) : Optional.empty();
            }
          }
        });
  }

  private static List<Deposit> readDeposits(PreparedStatement statement)
      throws java.sql.SQLException {
    try (ResultSet rows = statement.executeQuery()) {
      List<Deposit> deposits = new ArrayList<>();
      while (rows.next()) {
        deposits.add(readDeposit(rows));
      }
      return List.copyOf(deposits);
    }
  }

  private static Deposit readDeposit(ResultSet rows) throws java.sql.SQLException {
    ChainId chainId = new ChainId(rows.getLong("chain_id"));
    return new Deposit(
        rows.getObject("id", UUID.class),
        new MerchantId(rows.getString("merchant_id")),
        rows.getString("wallet_reference"),
        rows.getObject("asset_id", UUID.class),
        new ChainEventKey(
            chainId,
            new TransactionHash(rows.getString("tx_hash")),
            rows.getBigDecimal("log_index").toBigIntegerExact()),
        EvmAddress.parse(rows.getString("sender_address")),
        EvmAddress.parse(rows.getString("recipient_address")),
        AtomicAmount.of(rows.getBigDecimal("amount_atomic").toBigIntegerExact()),
        rows.getBigDecimal("block_number").toBigIntegerExact(),
        rows.getString("block_hash"),
        DepositStatus.valueOf(rows.getString("status")),
        rows.getObject("credit_journal_id", UUID.class),
        rows.getObject("reversal_journal_id", UUID.class),
        rows.getTimestamp("detected_at").toInstant(),
        rows.getTimestamp("updated_at").toInstant());
  }

  private static LedgerJournal readJournal(ResultSet rows, List<LedgerEntry> entries)
      throws java.sql.SQLException {
    return new LedgerJournal(
        rows.getObject("id", UUID.class),
        new MerchantId(rows.getString("merchant_id")),
        rows.getObject("asset_id", UUID.class),
        LedgerJournalType.valueOf(rows.getString("journal_type")),
        rows.getString("business_key"),
        rows.getObject("original_journal_id", UUID.class),
        rows.getTimestamp("created_at").toInstant(),
        entries);
  }

  private static void bindDeposit(PreparedStatement statement, Deposit deposit)
      throws java.sql.SQLException {
    statement.setObject(1, deposit.id());
    statement.setString(2, deposit.businessKey());
    statement.setString(3, deposit.merchantId().value());
    statement.setString(4, deposit.walletReference());
    statement.setObject(5, deposit.assetId());
    statement.setLong(6, deposit.eventKey().chainId().value());
    statement.setString(7, deposit.eventKey().transactionHash().value());
    statement.setBigDecimal(8, new BigDecimal(deposit.eventKey().logIndex()));
    statement.setString(9, deposit.sender().canonical());
    statement.setString(10, deposit.recipient().canonical());
    statement.setBigDecimal(11, new BigDecimal(deposit.amount().asBigInteger()));
    statement.setBigDecimal(12, new BigDecimal(deposit.blockNumber()));
    statement.setString(13, deposit.blockHash());
    statement.setString(14, deposit.status().name());
    statement.setObject(15, deposit.creditJournalId());
    statement.setObject(16, deposit.reversalJournalId());
    statement.setTimestamp(17, Timestamp.from(deposit.detectedAt()));
    statement.setTimestamp(18, Timestamp.from(deposit.updatedAt()));
  }
}
