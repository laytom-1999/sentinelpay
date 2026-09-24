package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.ChainEventKey;
import io.sentinelpay.chain.indexer.Erc20TransferEvent;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.Deposit;
import io.sentinelpay.funds.DepositAddress;
import io.sentinelpay.funds.DepositService;
import io.sentinelpay.funds.JdbcAssetRegistry;
import io.sentinelpay.funds.JdbcDepositAddressRegistry;
import io.sentinelpay.funds.JdbcFundsStore;
import io.sentinelpay.funds.OutboxFundsEventRecorder;
import io.sentinelpay.payment.JdbcOutboxStore;
import io.sentinelpay.payment.JdbcTransactionException;
import io.sentinelpay.payment.JdbcTransactionManager;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class FundsLedgerPostgresIntegrationTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final MerchantId MERCHANT = new MerchantId("funds-postgres-merchant");
  private static final EvmAddress TOKEN_A = address("11");
  private static final EvmAddress TOKEN_B = address("12");
  private static final EvmAddress RECIPIENT = address("33");
  private static final Instant NOW = Instant.parse("2026-08-11T02:00:00Z");

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  private static PGSimpleDataSource dataSource;

  @BeforeAll
  static void migrate() {
    dataSource = new PGSimpleDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
  }

  @Test
  void concurrentWorkersAndRestartCreditOneBalancedJournalOnly() throws Exception {
    JdbcTransactionManager transactions = new JdbcTransactionManager(dataSource);
    JdbcAssetRegistry assets = new JdbcAssetRegistry(transactions);
    JdbcDepositAddressRegistry addresses = new JdbcDepositAddressRegistry(transactions);
    Asset asset = Asset.enabled(CHAIN_ID, TOKEN_A, 6, "USDC-A");
    assets.register(asset);
    addresses.register(
        DepositAddress.active(MERCHANT, "wallet-main", CHAIN_ID, RECIPIENT));
    JdbcFundsStore firstStore = new JdbcFundsStore(transactions);
    JdbcOutboxStore outbox = new JdbcOutboxStore(transactions);
    DepositService first = service(assets, addresses, firstStore, outbox, transactions);
    Deposit deposit = first.detect(transfer("41", TOKEN_A, BigInteger.valueOf(999))).orElseThrow();
    first.markConfirming(deposit.id());

    JdbcTransactionManager restartedTransactions = new JdbcTransactionManager(dataSource);
    JdbcAssetRegistry restartedAssets = new JdbcAssetRegistry(restartedTransactions);
    JdbcDepositAddressRegistry restartedAddresses =
        new JdbcDepositAddressRegistry(restartedTransactions);
    JdbcFundsStore restartedStore = new JdbcFundsStore(restartedTransactions);
    DepositService restarted =
        service(
            restartedAssets,
            restartedAddresses,
            restartedStore,
            new JdbcOutboxStore(restartedTransactions),
            restartedTransactions);

    try (var executor = Executors.newFixedThreadPool(2)) {
      List<Future<Integer>> results =
          executor.invokeAll(
              List.of(
                  () -> first.creditFinalized(CHAIN_ID, BigInteger.TEN, 1),
                  () -> restarted.creditFinalized(CHAIN_ID, BigInteger.TEN, 1)));
      assertEquals(1, results.get(0).get() + results.get(1).get());
    }

    Deposit restored = restartedStore.findDeposit(deposit.id()).orElseThrow();
    assertEquals("CREDITED", restored.status().name());
    assertEquals(1, restartedStore.findJournalsByMerchant(MERCHANT).size());
    assertEquals("999", restartedStore.balance(MERCHANT, asset.id()).available().value());
    assertEquals("0", restartedStore.balance(MERCHANT, asset.id()).frozen().value());
    assertEquals(3, outbox.claimUnpublished(10).size());
  }

  @Test
  void databaseRejectsUnbalancedAndCrossAssetJournals() {
    JdbcTransactionManager transactions = new JdbcTransactionManager(dataSource);
    JdbcAssetRegistry assets = new JdbcAssetRegistry(transactions);
    Asset assetA = Asset.enabled(CHAIN_ID, TOKEN_A, 6, "USDC-A");
    Asset assetB = Asset.enabled(CHAIN_ID, TOKEN_B, 18, "DAI-B");
    assets.register(assetA);
    assets.register(assetB);

    assertThrows(
        JdbcTransactionException.class,
        () -> insertInvalidJournal(transactions, assetA.id(), assetA.id(), false));
    assertThrows(
        JdbcTransactionException.class,
        () -> insertInvalidJournal(transactions, assetA.id(), assetB.id(), true));
    assertEquals(0, journalCountForBusinessPrefix("invalid-ledger:"));
  }

  private static DepositService service(
      JdbcAssetRegistry assets,
      JdbcDepositAddressRegistry addresses,
      JdbcFundsStore store,
      JdbcOutboxStore outbox,
      JdbcTransactionManager transactions) {
    return new DepositService(
        assets,
        addresses,
        store,
        new OutboxFundsEventRecorder(outbox),
        transactions,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static Erc20TransferEvent transfer(
      String transactionOctet, EvmAddress token, BigInteger amount) {
    return new Erc20TransferEvent(
        new ChainEventKey(
            CHAIN_ID, new TransactionHash(hash(transactionOctet)), BigInteger.ZERO),
        BigInteger.TEN,
        hash("10"),
        token,
        address("22"),
        RECIPIENT,
        amount);
  }

  private static void insertInvalidJournal(
      JdbcTransactionManager transactions,
      UUID journalAssetId,
      UUID secondEntryAssetId,
      boolean balanced) {
    UUID journalId = UUID.randomUUID();
    String businessKey = "invalid-ledger:" + journalId;
    transactions.required(
        () -> {
          transactions.withConnection(
              connection -> {
                try (PreparedStatement statement =
                    connection.prepareStatement(
                        """
                        insert into ledger_journal (
                          id, merchant_id, asset_id, journal_type, business_key, created_at)
                        values (?, ?, ?, 'DEPOSIT_CREDIT', ?, ?)
                        """)) {
                  statement.setObject(1, journalId);
                  statement.setString(2, MERCHANT.value());
                  statement.setObject(3, journalAssetId);
                  statement.setString(4, businessKey);
                  statement.setTimestamp(5, Timestamp.from(NOW));
                  statement.executeUpdate();
                }
                insertEntry(
                    connection,
                    journalId,
                    journalAssetId,
                    "ASSET_CLEARING",
                    null,
                    "DEBIT",
                    BigInteger.TEN);
                if (balanced) {
                  insertEntry(
                      connection,
                      journalId,
                      secondEntryAssetId,
                      "MERCHANT_AVAILABLE",
                      MERCHANT.value(),
                      "CREDIT",
                      BigInteger.TEN);
                }
                return null;
              });
        });
  }

  private static void insertEntry(
      java.sql.Connection connection,
      UUID journalId,
      UUID assetId,
      String accountType,
      String merchantId,
      String direction,
      BigInteger amount)
      throws java.sql.SQLException {
    try (PreparedStatement statement =
        connection.prepareStatement(
            """
            insert into ledger_entry (
              id, journal_id, asset_id, account_type, merchant_id, direction,
              amount_atomic, created_at)
            values (?, ?, ?, ?, ?, ?, ?, ?)
            """)) {
      statement.setObject(1, UUID.randomUUID());
      statement.setObject(2, journalId);
      statement.setObject(3, assetId);
      statement.setString(4, accountType);
      statement.setString(5, merchantId);
      statement.setString(6, direction);
      statement.setBigDecimal(7, new BigDecimal(amount));
      statement.setTimestamp(8, Timestamp.from(NOW));
      statement.executeUpdate();
    }
  }

  private static long journalCountForBusinessPrefix(String prefix) {
    try (var connection = dataSource.getConnection();
        var statement =
            connection.prepareStatement(
                "select count(*) from ledger_journal where business_key like ?")) {
      statement.setString(1, prefix + "%");
      try (ResultSet rows = statement.executeQuery()) {
        rows.next();
        return rows.getLong(1);
      }
    } catch (java.sql.SQLException exception) {
      throw new IllegalStateException(exception);
    }
  }

  private static EvmAddress address(String octet) {
    return EvmAddress.parse("0x" + octet.repeat(20));
  }

  private static String hash(String octet) {
    return "0x" + octet.repeat(32);
  }
}
