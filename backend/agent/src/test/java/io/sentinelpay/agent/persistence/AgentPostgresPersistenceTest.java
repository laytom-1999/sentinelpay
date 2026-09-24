package io.sentinelpay.agent.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.agent.action.JdbcSafeActionStore;
import io.sentinelpay.agent.action.SafeActionStatus;
import io.sentinelpay.agent.action.SafeErc20Action;
import io.sentinelpay.agent.action.SafeErc20TransferDraft;
import io.sentinelpay.agent.approval.ApprovalActionType;
import io.sentinelpay.agent.approval.ApprovalRequest;
import io.sentinelpay.agent.approval.ApprovalStatus;
import io.sentinelpay.agent.approval.ApprovalTargetType;
import io.sentinelpay.agent.approval.JdbcApprovalRequestStore;
import io.sentinelpay.agent.audit.AgentAuditEntry;
import io.sentinelpay.agent.audit.JdbcAgentAuditStore;
import io.sentinelpay.agent.knowledge.Chunk;
import io.sentinelpay.agent.knowledge.JdbcPgVectorStore;
import io.sentinelpay.chain.gateway.ChainSimulationEvidence;
import io.sentinelpay.chain.gateway.Erc20TransferRequestFactory;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AgentPostgresPersistenceTest {
  @Container
  private static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  @BeforeAll
  void migrate() {
    Flyway.configure()
        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  @Test
  void pgvectorPersistsTopKAndFiltersOtherMerchants() {
    JdbcPgVectorStore store = store();
    store.rebuild(
        List.of(
            chunk("global", null, vector(0)),
            chunk("merchant-a", "merchant-a", vector(1)),
            chunk("merchant-b", "merchant-b", vector(2))));

    var matches = store.search(vector(1), 10, "merchant-a");

    assertEquals("merchant-a", matches.getFirst().chunk().documentId());
    assertTrue(matches.stream().anyMatch(match -> match.chunk().documentId().equals("global")));
    assertFalse(matches.stream().anyMatch(match -> match.chunk().documentId().equals("merchant-b")));
    assertEquals(3, store().size());
  }

  @Test
  void auditAndApprovalSurviveAdapterRecreation() {
    ObjectMapper objectMapper = new ObjectMapper();
    UUID auditId = UUID.randomUUID();
    JdbcAgentAuditStore audit = new JdbcAgentAuditStore(dataSource(), objectMapper);
    audit.append(
        new AgentAuditEntry(
            auditId,
            "conversation-persisted",
            "merchant-a",
            "ops-a",
            "openai-compatible",
            "test-model",
            "prompt/1",
            "bounded digest",
            List.of("get_payment_status"),
            List.of("docs/runbook.md#runbook"),
            "ANSWERED",
            Duration.ofMillis(35),
            18,
            11,
            7,
            18,
            "trace-persisted",
            Instant.parse("2026-08-11T00:00:00Z")));

    UUID approvalId = UUID.randomUUID();
    UUID targetId = UUID.randomUUID();
    JdbcApprovalRequestStore approvals = new JdbcApprovalRequestStore(dataSource());
    ApprovalRequest pending =
        ApprovalRequest.pending(
            approvalId,
            "merchant-a",
            ApprovalTargetType.PAYMENT,
            targetId,
            ApprovalActionType.BOUNDED_RESCAN,
            "Receipt evidence is stale",
            "ops-a",
            Instant.parse("2026-08-11T00:00:00Z"));
    approvals.savePendingIfAbsent(pending);
    approvals.save(
        pending.decide(
            ApprovalStatus.APPROVED,
            "approver-a",
            Instant.parse("2026-08-11T00:01:00Z"),
            "RPC evidence checked"));

    AgentAuditEntry restoredAudit =
        new JdbcAgentAuditStore(dataSource(), objectMapper).entries().stream()
            .filter(entry -> entry.id().equals(auditId))
            .findFirst()
            .orElseThrow();
    ApprovalRequest restoredApproval =
        new JdbcApprovalRequestStore(dataSource()).findById(approvalId).orElseThrow();

    assertEquals("openai-compatible", restoredAudit.providerName());
    assertEquals(18, restoredAudit.totalTokens());
    assertEquals(List.of("docs/runbook.md#runbook"), restoredAudit.retrievalReferences());
    assertEquals(ApprovalStatus.APPROVED, restoredApproval.status());
    assertEquals("approver-a", restoredApproval.decidedBy());
    assertEquals(Instant.parse("2026-08-11T00:15:00Z"), restoredApproval.expiresAt());
  }

  @Test
  void expiredApprovalTransitionIsAtomicAndReleasesThePendingUniqueKey() {
    JdbcApprovalRequestStore approvals = new JdbcApprovalRequestStore(dataSource());
    UUID targetId = UUID.randomUUID();
    ApprovalRequest pending = pendingApproval(targetId, "ops-expiry");
    approvals.savePendingIfAbsent(pending);

    assertEquals(
        List.of(pending.id()),
        approvals.findPendingExpiredBy(pending.expiresAt(), 10).stream()
            .map(ApprovalRequest::id)
            .toList());
    ApprovalRequest expired = pending.expire("system:approval-ttl", pending.expiresAt());
    assertTrue(approvals.saveIfPending(expired));
    assertFalse(
        approvals.saveIfPending(
            pending.cancel("ops-late", pending.requestedAt().plusSeconds(60), "late")));
    assertEquals(ApprovalStatus.EXPIRED, approvals.findById(pending.id()).orElseThrow().status());

    ApprovalRequest replacement =
        ApprovalRequest.pending(
            UUID.randomUUID(),
            "merchant-concurrent",
            ApprovalTargetType.PAYMENT,
            targetId,
            ApprovalActionType.RETRY_RECEIPT_LOOKUP,
            "Fresh approval after expiry",
            "ops-fresh",
            pending.expiresAt());
    assertEquals(replacement.id(), approvals.savePendingIfAbsent(replacement).id());
  }

  @Test
  void v11BackfillsExistingApprovalExpiryDuringForwardMigration() {
    String databaseName = "approval_upgrade_" + UUID.randomUUID().toString().replace("-", "");
    new org.springframework.jdbc.core.JdbcTemplate(dataSource())
        .execute("create database " + databaseName);
    String upgradeUrl =
        POSTGRES
            .getJdbcUrl()
            .replace("/" + POSTGRES.getDatabaseName(), "/" + databaseName);

    Flyway.configure()
        .dataSource(upgradeUrl, POSTGRES.getUsername(), POSTGRES.getPassword())
        .locations("classpath:db/migration")
        .target("10")
        .load()
        .migrate();

    UUID approvalId = UUID.randomUUID();
    UUID targetId = UUID.randomUUID();
    Instant createdAt = Instant.parse("2026-08-14T00:00:00Z");
    new org.springframework.jdbc.core.JdbcTemplate(dataSource(upgradeUrl))
        .update(
            """
            insert into approval_request
                (id, merchant_id, target_type, target_id, action_type, status,
                 requested_by, created_at, reason)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            approvalId,
            "merchant-upgrade",
            ApprovalTargetType.PAYMENT.name(),
            targetId,
            ApprovalActionType.BOUNDED_RESCAN.name(),
            ApprovalStatus.PENDING_APPROVAL.name(),
            "ops-upgrade",
            java.time.OffsetDateTime.ofInstant(createdAt, java.time.ZoneOffset.UTC),
            "Legacy row before approval TTL");

    Flyway.configure()
        .dataSource(upgradeUrl, POSTGRES.getUsername(), POSTGRES.getPassword())
        .locations("classpath:db/migration")
        .load()
        .migrate();

    ApprovalRequest restored =
        new JdbcApprovalRequestStore(dataSource(upgradeUrl)).findById(approvalId).orElseThrow();
    assertEquals(createdAt.plus(Duration.ofMinutes(15)), restored.expiresAt());
  }

  @Test
  void concurrentPendingApprovalInsertsConvergeOnTheUniqueTargetAction() throws Exception {
    JdbcApprovalRequestStore approvals = new JdbcApprovalRequestStore(dataSource());
    UUID targetId = UUID.randomUUID();
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
      var first =
          executor.submit(
              () -> {
                start.await();
                return approvals.savePendingIfAbsent(pendingApproval(targetId, "ops-first"));
              });
      var second =
          executor.submit(
              () -> {
                start.await();
                return approvals.savePendingIfAbsent(pendingApproval(targetId, "ops-second"));
              });

      start.countDown();
      assertEquals(first.get().id(), second.get().id());
    }
    assertEquals(
        1,
        approvals.findByMerchantId("merchant-concurrent").stream()
            .filter(request -> request.targetId().equals(targetId))
            .count());
  }

  @Test
  void safeActionApprovalAndOneTimeExecutionLeaseSurviveAdapterRecreation() throws Exception {
    ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    JdbcSafeActionStore first = new JdbcSafeActionStore(dataSource(), objectMapper);
    SafeErc20Action building = safeBuilding("jdbc-safe-action-" + UUID.randomUUID());
    assertTrue(first.reserveBuilding(building, BigInteger.valueOf(1_000)).created());
    SafeErc20Action ready = first.saveReady(ready(building));

    JdbcSafeActionStore restarted = new JdbcSafeActionStore(dataSource(), objectMapper);
    SafeErc20Action restored = restarted.find(ready.id()).orElseThrow();
    assertEquals(SafeActionStatus.PENDING_APPROVAL, restored.status());
    assertEquals(ready.approvalPayloadHash(), restored.approvalPayloadHash());
    restarted.approve(
        restored.id(), restored.approvalPayloadHash(), "approver-jdbc", restored.updatedAt());

    CountDownLatch start = new CountDownLatch(1);
    AtomicInteger winners = new AtomicInteger();
    try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
      var tasks =
          java.util.stream.IntStream.range(0, 16)
              .<java.util.concurrent.Callable<Void>>mapToObj(
                  index ->
                      () -> {
                        start.await();
                        if (new JdbcSafeActionStore(dataSource(), objectMapper)
                            .acquireExecution(
                                ready.id(),
                                "executor-" + index,
                                ready.updatedAt().plusSeconds(1),
                                ready.updatedAt().plusSeconds(31))
                            .isPresent()) {
                          winners.incrementAndGet();
                        }
                        return null;
                      })
              .toList();
      var futures = tasks.stream().map(executor::submit).toList();
      start.countDown();
      for (var future : futures) {
        future.get();
      }
    }

    assertEquals(1, winners.get());
    assertEquals(SafeActionStatus.EXECUTING, restarted.find(ready.id()).orElseThrow().status());
  }

  private JdbcPgVectorStore store() {
    return new JdbcPgVectorStore(dataSource(), 256);
  }

  private javax.sql.DataSource dataSource() {
    return dataSource(POSTGRES.getJdbcUrl());
  }

  private javax.sql.DataSource dataSource(String jdbcUrl) {
    org.postgresql.ds.PGSimpleDataSource dataSource = new org.postgresql.ds.PGSimpleDataSource();
    dataSource.setUrl(jdbcUrl);
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    return dataSource;
  }

  private static Chunk chunk(String id, String merchantId, double[] embedding) {
    return new Chunk(id, id, "docs/" + id + ".md", merchantId, "evidence " + id, embedding);
  }

  private static double[] vector(int position) {
    double[] vector = new double[256];
    vector[position] = 1.0;
    return vector;
  }

  private static ApprovalRequest pendingApproval(UUID targetId, String requestedBy) {
    return ApprovalRequest.pending(
        UUID.randomUUID(),
        "merchant-concurrent",
        ApprovalTargetType.PAYMENT,
        targetId,
        ApprovalActionType.RETRY_RECEIPT_LOOKUP,
        "Concurrent convergence test",
        requestedBy,
        Instant.parse("2026-08-11T00:00:00Z"));
  }

  private static SafeErc20Action safeBuilding(String idempotencyKey) {
    Instant now = Instant.parse("2026-08-12T00:00:00Z");
    SafeErc20TransferDraft draft =
        new SafeErc20TransferDraft(
            new MerchantId("merchant-safe-jdbc"),
            new ChainId(31_337),
            EvmAddress.parse("0x1111111111111111111111111111111111111111"),
            EvmAddress.parse("0x2222222222222222222222222222222222222222"),
            EvmAddress.parse("0x3333333333333333333333333333333333333333"),
            new AtomicAmount("25"));
    return SafeErc20Action.building(
        UUID.randomUUID(),
        new IdempotencyKey(idempotencyKey),
        RequestHash.sha256OfCanonicalUtf8(idempotencyKey),
        draft,
        "safe-v1",
        now);
  }

  private static SafeErc20Action ready(SafeErc20Action building) {
    var draft = building.draft();
    var transfer =
        new Erc20TransferRequestFactory()
            .create(draft.tokenAddress(), draft.recipient(), draft.amount());
    UUID withdrawalId = UUID.randomUUID();
    TransactionOperation operation =
        TransactionOperation.create(
            "WITHDRAWAL",
            withdrawalId,
            draft.merchantId(),
            TransactionOperationType.SAFE_ERC20_TRANSFER,
            new TransactionCall(
                draft.chainId(),
                draft.signerAddress(),
                transfer.target(),
                BigInteger.ZERO,
                transfer.data()),
            building.createdAt());
    PreparedTransaction prepared =
        PreparedTransaction.create(
            operation.call(),
            BigInteger.valueOf(7),
            BigInteger.valueOf(100_000),
            BigInteger.ONE,
            BigInteger.TWO);
    return building.ready(
        withdrawalId,
        operation.id(),
        prepared,
        new ChainSimulationEvidence(
            BigInteger.TEN, "0x01", "postgres-test", building.createdAt()),
        building.createdAt().plusSeconds(300),
        building.createdAt());
  }
}
