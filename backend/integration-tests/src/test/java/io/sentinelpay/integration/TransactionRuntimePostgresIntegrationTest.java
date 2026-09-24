package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.transaction.JdbcTransactionRuntimeStore;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionAttemptStatus;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Callable;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.web3j.crypto.Hash;

@Testcontainers(disabledWithoutDocker = true)
class TransactionRuntimePostgresIntegrationTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0x1111111111111111111111111111111111111111");
  private static final EvmAddress TARGET =
      EvmAddress.parse("0x2222222222222222222222222222222222222222");
  private static final Instant NOW = Instant.parse("2026-08-10T00:00:00Z");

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
  void twoRuntimeInstancesAllocateDifferentNoncesForTheSameSigner() throws Exception {
    JdbcTransactionRuntimeStore first = new JdbcTransactionRuntimeStore(dataSource);
    JdbcTransactionRuntimeStore second = new JdbcTransactionRuntimeStore(dataSource);
    TransactionOperation left = first.createOrGetOperation(operation(UUID.randomUUID()));
    TransactionOperation right = second.createOrGetOperation(operation(UUID.randomUUID()));

    try (var executor = Executors.newFixedThreadPool(2)) {
      var results =
          executor.invokeAll(
              List.<Callable<BigInteger>>of(
                  () ->
                      first.reserveNonce(
                              left.id(), CHAIN_ID, SIGNER, BigInteger.valueOf(73), NOW)
                          .nonce(),
                  () ->
                      second.reserveNonce(
                              right.id(), CHAIN_ID, SIGNER, BigInteger.valueOf(73), NOW)
                          .nonce()));
      BigInteger leftNonce = results.getFirst().get();
      BigInteger rightNonce = results.get(1).get();

      assertNotEquals(leftNonce, rightNonce);
      assertEquals(
          List.of(BigInteger.valueOf(73), BigInteger.valueOf(74)),
          java.util.stream.Stream.of(leftNonce, rightNonce).sorted().toList());
    }
  }

  @Test
  void aRestartedStoreRecoversTheExactSignedAttempt() {
    JdbcTransactionRuntimeStore first = new JdbcTransactionRuntimeStore(dataSource);
    TransactionOperation operation = first.createOrGetOperation(operation(UUID.randomUUID()));
    var reservation =
        first.reserveNonce(operation.id(), CHAIN_ID, SIGNER, BigInteger.valueOf(90), NOW);
    PreparedTransaction prepared =
        PreparedTransaction.create(
            operation.call(),
            reservation.nonce(),
            BigInteger.valueOf(100_000),
            BigInteger.valueOf(1_000_000_000L),
            BigInteger.valueOf(2_000_000_000L));
    TransactionAttempt attempt =
        first.createAttempt(
            TransactionAttempt.prepared(operation.id(), 1, reservation, prepared, null, NOW));
    String rawTransaction = "0x" + "12".repeat(32);
    TransactionHash localHash = new TransactionHash(Hash.sha3(rawTransaction));
    first.saveAttempt(
        attempt.signed(new SignedTransaction(prepared, rawTransaction, localHash), NOW.plusSeconds(1)));

    JdbcTransactionRuntimeStore restarted = new JdbcTransactionRuntimeStore(dataSource);
    TransactionAttempt recovered = restarted.findLatestAttempt(operation.id()).orElseThrow();

    assertEquals(TransactionAttemptStatus.SIGNED, recovered.status());
    assertEquals(reservation.nonce(), recovered.nonce());
    assertEquals(rawTransaction, recovered.rawTransaction());
    assertEquals(localHash, recovered.transactionHash());
  }

  private static TransactionOperation operation(UUID aggregateId) {
    return TransactionOperation.create(
        "RUNTIME_TEST",
        aggregateId,
        new MerchantId("demo-merchant"),
        TransactionOperationType.ERC20_TRANSFER,
        new TransactionCall(CHAIN_ID, SIGNER, TARGET, BigInteger.ZERO, "0x1234"),
        NOW);
  }
}
