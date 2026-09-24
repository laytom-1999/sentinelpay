package io.sentinelpay.agent.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.agent.tool.AgentToolRegistry;
import io.sentinelpay.agent.tool.impl.CreateApprovalRequestTool;
import io.sentinelpay.domain.access.AccessDeniedException;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.PaymentId;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.payment.InMemoryPaymentIntentRepository;
import io.sentinelpay.reconciliation.InMemoryReconciliationCaseStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Approvals are created pending, decided only by approvers, and never execute anything. */
class ApprovalServiceTest {
  private static final Instant NOW = Instant.parse("2026-08-04T00:00:00Z");
  private static final ActorPrincipal OPS_VIEWER =
      new ActorPrincipal(
          "demo-ops-viewer",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_VIEWER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal APPROVER =
      new ActorPrincipal(
          "demo-approver",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.APPROVER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal MERCHANT_API =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Test
  void createsAPendingApprovalForAnExistingPaymentAndDecidesIt() {
    Fixture fixture = new Fixture();

    ApprovalRequest created =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.BOUNDED_RESCAN,
            "Receipt evidence is stale");
    assertEquals(ApprovalStatus.PENDING_APPROVAL, created.status());
    assertEquals("demo-ops-viewer", created.requestedBy());
    assertEquals(NOW.plus(Duration.ofMinutes(15)), created.expiresAt());

    ApprovalRequest approved = fixture.service.decide(APPROVER, created.id(), true, "Checked the RPC");
    assertEquals(ApprovalStatus.APPROVED, approved.status());
    assertEquals("demo-approver", approved.decidedBy());

    assertThrows(
        InvalidApprovalTransitionException.class,
        () -> fixture.service.decide(APPROVER, created.id(), false, "Second decision"));
  }

  @Test
  void expiresDueApprovalsBeforeAHumanCanDecideAndAllowsAFreshRequest() {
    MutableClock clock = new MutableClock(NOW);
    Fixture fixture = new Fixture(clock, Duration.ofMinutes(5));
    ApprovalRequest created =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.BOUNDED_RESCAN,
            "Receipt evidence is stale");

    clock.advance(Duration.ofMinutes(5));
    assertThrows(
        InvalidApprovalTransitionException.class,
        () -> fixture.service.decide(APPROVER, created.id(), true, "Too late"));

    ApprovalRequest expired = fixture.store.findById(created.id()).orElseThrow();
    assertEquals(ApprovalStatus.EXPIRED, expired.status());
    assertEquals(clock.instant(), expired.decidedAt());
    assertEquals(ApprovalService.EXPIRY_ACTOR_ID, expired.decidedBy());

    ApprovalRequest replacement =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.BOUNDED_RESCAN,
            "Fresh evidence review");
    assertNotEquals(created.id(), replacement.id());
    assertEquals(ApprovalStatus.PENDING_APPROVAL, replacement.status());
  }

  @Test
  void decisionUsesOneTimeSnapshotAtTheExpiryBoundary() {
    MutableClock clock = new MutableClock(NOW);
    Fixture fixture = new Fixture(clock, Duration.ofMinutes(5));
    ApprovalRequest created =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.BOUNDED_RESCAN,
            "Boundary review");

    clock.advanceAfterNextRead(Duration.ofMinutes(5));
    ApprovalRequest approved =
        fixture.service.decide(APPROVER, created.id(), true, "Started before expiry");

    assertEquals(ApprovalStatus.APPROVED, approved.status());
    assertEquals(NOW, approved.decidedAt());
  }

  @Test
  void lazyReadsAndBoundedSweepConvergeExpiredRowsThroughTheStateMachine() {
    MutableClock clock = new MutableClock(NOW);
    Fixture fixture = new Fixture(clock, Duration.ofMinutes(1));
    ApprovalRequest first =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.RETRY_RECEIPT_LOOKUP,
            "first expiring request");
    UUID secondPaymentId = fixture.addPayment();
    ApprovalRequest second =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            secondPaymentId,
            ApprovalActionType.RETRY_RECEIPT_LOOKUP,
            "second expiring request");

    clock.advance(Duration.ofMinutes(2));
    assertEquals(1, fixture.service.expirePending(1));
    assertEquals(1, fixture.service.expirePending(1));
    assertEquals(0, fixture.service.expirePending(1));
    assertEquals(ApprovalStatus.EXPIRED, fixture.service.find(APPROVER, first.id()).orElseThrow().status());
    assertEquals(ApprovalStatus.EXPIRED, fixture.service.find(APPROVER, second.id()).orElseThrow().status());
  }

  @Test
  void rejectsApprovalsReferencingMissingTargetsOrUnapprovedActionTypes() {
    Fixture fixture = new Fixture();

    AgentToolException missingTarget =
        assertThrows(
            AgentToolException.class,
            () ->
                fixture.service.create(
                    OPS_VIEWER,
                    ApprovalTargetType.PAYMENT,
                    UUID.randomUUID(),
                    ApprovalActionType.BOUNDED_RESCAN,
                    "reason"));
    assertEquals("NOT_FOUND", missingTarget.code());

    assertThrows(
        IllegalArgumentException.class,
        () ->
            fixture.service.create(
                OPS_VIEWER,
                ApprovalTargetType.PAYMENT,
                fixture.paymentId,
                ApprovalActionType.BOUNDED_RESCAN,
                " "));
  }

  @Test
  void repeatsTheSamePendingApprovalInsteadOfStacking() {
    Fixture fixture = new Fixture();

    ApprovalRequest first =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.RETRY_RECEIPT_LOOKUP,
            "first");
    ApprovalRequest second =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.RETRY_RECEIPT_LOOKUP,
            "second");

    assertEquals(first.id(), second.id());
    assertEquals(1, fixture.store.findByMerchantId("demo-merchant").size());
  }

  @Test
  void concurrentRequestsConvergeOnOnePendingApproval() throws Exception {
    Fixture fixture = new Fixture();
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
      var first =
          executor.submit(
              () -> {
                start.await();
                return fixture.service.create(
                    OPS_VIEWER,
                    ApprovalTargetType.PAYMENT,
                    fixture.paymentId,
                    ApprovalActionType.RETRY_RECEIPT_LOOKUP,
                    "first concurrent request");
              });
      var second =
          executor.submit(
              () -> {
                start.await();
                return fixture.service.create(
                    OPS_VIEWER,
                    ApprovalTargetType.PAYMENT,
                    fixture.paymentId,
                    ApprovalActionType.RETRY_RECEIPT_LOOKUP,
                    "second concurrent request");
              });

      start.countDown();
      assertEquals(first.get().id(), second.get().id());
    }
    assertEquals(1, fixture.store.findByMerchantId("demo-merchant").size());
  }

  @Test
  void timedOutApprovalToolReportsUnknownBecauseTheInsertMayHaveCompleted()
      throws InterruptedException {
    UUID paymentId = UUID.randomUUID();
    InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    payments.save(payment(paymentId));
    BlockingPendingStore approvals = new BlockingPendingStore();
    ApprovalService service =
        new ApprovalService(
            approvals,
            payments,
            new InMemoryReconciliationCaseStore(),
            new DefaultAuthorizationService(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    try (AgentToolRegistry registry = new AgentToolRegistry(Duration.ofMillis(20))) {
      registry.registerControlledSideEffect(new CreateApprovalRequestTool(service));
      Map<String, Object> result =
          registry.invoke(
              CreateApprovalRequestTool.NAME,
              OPS_VIEWER,
              Map.of(
                  "targetType", "PAYMENT",
                  "targetId", paymentId.toString(),
                  "actionType", "RETRY_RECEIPT_LOOKUP",
                  "reason", "Receipt evidence is stale"));

      assertEquals("TOOL_RESULT_UNKNOWN", errorCode(result));
      assertTrue(approvals.persisted.await(1, TimeUnit.SECONDS));
      assertEquals(1, approvals.findByMerchantId("demo-merchant").size());
    }
  }

  @Test
  void onlyApproversCanDecideAndOnlyRequestersOrOperatorsCancel() {
    Fixture fixture = new Fixture();
    ApprovalRequest created =
        fixture.service.create(
            OPS_VIEWER,
            ApprovalTargetType.PAYMENT,
            fixture.paymentId,
            ApprovalActionType.OPEN_RECONCILIATION_CASE,
            "needs a case");

    assertThrows(
        AccessDeniedException.class, () -> fixture.service.decide(MERCHANT_API, created.id(), true, "nope"));

    ApprovalRequest cancelled = fixture.service.cancel(OPS_VIEWER, created.id(), "obsolete");
    assertEquals(ApprovalStatus.CANCELLED, cancelled.status());
    assertNotEquals(created.status(), cancelled.status());
    assertTrue(cancelled.status().isTerminal());
  }

  private static final class Fixture {
    private final InMemoryApprovalRequestStore store = new InMemoryApprovalRequestStore();
    private final InMemoryPaymentIntentRepository payments = new InMemoryPaymentIntentRepository();
    private final ApprovalService service;
    private final UUID paymentId = UUID.randomUUID();

    private Fixture() {
      this(Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(15));
    }

    private Fixture(Clock clock, Duration ttl) {
      payments.save(payment(paymentId));
      service =
          new ApprovalService(
              store,
              payments,
              new InMemoryReconciliationCaseStore(),
              new DefaultAuthorizationService(),
              clock,
              ttl);
    }

    private UUID addPayment() {
      UUID id = UUID.randomUUID();
      payments.save(payment(id));
      return id;
    }
  }

  private static PaymentIntent payment(UUID paymentId) {
    return PaymentIntent.create(
        new PaymentId(paymentId),
        new MerchantId("demo-merchant"),
        new IdempotencyKey("approval-test-key-" + paymentId),
        RequestHash.sha256OfCanonicalUtf8("approval-test"),
        new ChainId(31_337),
        new io.sentinelpay.domain.payment.Token(
            EvmAddress.parse("0x1111111111111111111111111111111111111111"), 6),
        new AtomicAmount("12500000"),
        EvmAddress.parse("0x2222222222222222222222222222222222222222"),
        NOW,
        ActorType.SERVICE_ACCOUNT);
  }

  private static String errorCode(Map<String, Object> result) {
    Object error = result.get("error");
    assertTrue(error instanceof Map<?, ?>);
    return String.valueOf(((Map<?, ?>) error).get("code"));
  }

  private static final class BlockingPendingStore implements ApprovalRequestStore {
    private final InMemoryApprovalRequestStore delegate = new InMemoryApprovalRequestStore();
    private final CountDownLatch persisted = new CountDownLatch(1);

    @Override
    public ApprovalRequest savePendingIfAbsent(ApprovalRequest request) {
      try {
        Thread.sleep(10_000);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      }
      ApprovalRequest saved = delegate.savePendingIfAbsent(request);
      persisted.countDown();
      return saved;
    }

    @Override
    public void save(ApprovalRequest request) {
      delegate.save(request);
    }

    @Override
    public boolean saveIfPending(ApprovalRequest request) {
      return delegate.saveIfPending(request);
    }

    @Override
    public Optional<ApprovalRequest> findById(UUID id) {
      return delegate.findById(id);
    }

    @Override
    public Optional<ApprovalRequest> findPendingByTarget(
        ApprovalTargetType targetType, UUID targetId, ApprovalActionType actionType) {
      return delegate.findPendingByTarget(targetType, targetId, actionType);
    }

    @Override
    public List<ApprovalRequest> findByMerchantId(String merchantId) {
      return delegate.findByMerchantId(merchantId);
    }

    @Override
    public List<ApprovalRequest> findPendingExpiredBy(Instant cutoff, int limit) {
      return delegate.findPendingExpiredBy(cutoff, limit);
    }
  }

  private static final class MutableClock extends Clock {
    private Instant instant;
    private Duration advanceAfterRead;

    private MutableClock(Instant instant) {
      this.instant = instant;
    }

    private void advance(Duration duration) {
      instant = instant.plus(duration);
    }

    private void advanceAfterNextRead(Duration duration) {
      advanceAfterRead = duration;
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      Instant current = instant;
      if (advanceAfterRead != null) {
        instant = instant.plus(advanceAfterRead);
        advanceAfterRead = null;
      }
      return current;
    }
  }
}
