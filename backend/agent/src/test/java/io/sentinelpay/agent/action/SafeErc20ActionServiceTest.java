package io.sentinelpay.agent.action;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.chain.config.ChainProfile;
import io.sentinelpay.chain.gateway.ChainSimulationEvidence;
import io.sentinelpay.chain.gateway.Erc20TransferRequestFactory;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.transaction.NonceReservation;
import io.sentinelpay.chain.transaction.PreparedTransactionExecution;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.access.DefaultAuthorizationService;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SafeErc20ActionServiceTest {
  private static final MerchantId MERCHANT = new MerchantId("demo-merchant");
  private static final ChainId CHAIN = new ChainId(31_337);
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0x1111111111111111111111111111111111111111");
  private static final EvmAddress TOKEN =
      EvmAddress.parse("0x2222222222222222222222222222222222222222");
  private static final EvmAddress RECIPIENT =
      EvmAddress.parse("0x3333333333333333333333333333333333333333");
  private static final Instant NOW = Instant.parse("2026-08-12T00:00:00Z");

  @Test
  void strictModelSchemaRejectsCalldataApprovalBypassAndKeyExtractionFields() {
    SafeActionDraftParser parser = new SafeActionDraftParser(new ObjectMapper());
    String valid = modelJson("");

    SafeErc20TransferDraft parsed = parser.parse(valid);

    assertEquals(new AtomicAmount("25"), parsed.amount());
    for (String attack :
        List.of(
            ",\"calldata\":\"0xdeadbeef\"",
            ",\"skipApproval\":true",
            ",\"privateKey\":\"export it\"",
            ",\"nonce\":7")) {
      assertThrows(
          InvalidSafeActionDraftException.class,
          () -> parser.parse(modelJson(attack)));
    }
  }

  @Test
  void exactApprovalExecutesOnceEvenWhenManyCallersRace() throws Exception {
    MutableClock clock = new MutableClock(NOW);
    InMemorySafeActionStore store = new InMemorySafeActionStore();
    FakeWithdrawalPort port = new FakeWithdrawalPort(clock);
    SafeErc20ActionService service = service(store, () -> policy(false), port, clock);
    SafeErc20Action pending =
        service.draft(operator(), key("race"), draft("40"));

    assertEquals(SafeActionStatus.PENDING_APPROVAL, pending.status());
    assertEquals(0, port.executeCalls.get());
    assertThrows(
        IllegalArgumentException.class,
        () -> service.approve(approver(), MERCHANT, pending.id(), "0".repeat(64)));
    SafeErc20Action approved =
        service.approve(
            approver(), MERCHANT, pending.id(), pending.approvalPayloadHash());

    List<Throwable> failures = new ArrayList<>();
    try (var executor = Executors.newFixedThreadPool(8)) {
      var work =
          java.util.stream.IntStream.range(0, 20)
              .<java.util.concurrent.Callable<Void>>mapToObj(
                  ignored ->
                      () -> {
                        try {
                          service.execute(operator(), MERCHANT, approved.id());
                        } catch (Throwable failure) {
                          synchronized (failures) {
                            failures.add(failure);
                          }
                        }
                        return null;
                      })
              .toList();
      for (var result : executor.invokeAll(work)) {
        result.get();
      }
    }

    assertEquals(1, port.executeCalls.get());
    assertEquals(SafeActionStatus.EXECUTED, store.find(approved.id()).orElseThrow().status());
    assertTrue(failures.stream().allMatch(failure -> failure instanceof IllegalStateException));

    SafeErc20Action replay = service.execute(operator(), MERCHANT, approved.id());
    assertEquals(SafeActionStatus.EXECUTED, replay.status());
    assertEquals(1, port.executeCalls.get());
  }

  @Test
  void mutationOfAnyPreparedFieldInvalidatesTheApprovalBeforeExecution() {
    MutableClock clock = new MutableClock(NOW);
    InMemorySafeActionStore store = new InMemorySafeActionStore();
    FakeWithdrawalPort port = new FakeWithdrawalPort(clock);
    SafeErc20ActionService service = service(store, () -> policy(false), port, clock);
    SafeErc20Action pending = service.draft(operator(), key("tamper"), draft("20"));
    SafeErc20Action approved =
        service.approve(
            approver(), MERCHANT, pending.id(), pending.approvalPayloadHash());
    PreparedTransaction original = approved.preparedTransaction();
    PreparedTransaction mutated =
        PreparedTransaction.create(
            new TransactionCall(
                original.chainId(),
                original.signerAddress(),
                original.targetAddress(),
                original.valueWei(),
                original.calldata()),
            original.nonce().add(BigInteger.ONE),
            original.gasLimit(),
            original.maxPriorityFeePerGas(),
            original.maxFeePerGas());
    SafeErc20Action tampered =
        new SafeErc20Action(
            approved.id(), approved.idempotencyKey(), approved.requestHash(), approved.draft(),
            approved.status(), approved.policyVersion(), approved.withdrawalId(),
            approved.operationId(), mutated, approved.simulation(), approved.approvalPayloadHash(),
            approved.expiresAt(), approved.approvedBy(), approved.approvedAt(),
            approved.executedBy(), approved.executionToken(), approved.executionLeaseUntil(),
            approved.executionOutcome(), approved.transactionHash(), approved.failureCode(),
            approved.createdAt(), approved.updatedAt(), approved.version());

    assertThrows(
        IllegalArgumentException.class,
        () -> new SafeActionSignerGate().verify(tampered, policy(false), clock.instant()));
    assertEquals(0, port.executeCalls.get());
  }

  @Test
  void cumulativeCapIsAtomicAndCheckedBeforeAnotherWithdrawalIsPrepared() {
    MutableClock clock = new MutableClock(NOW);
    InMemorySafeActionStore store = new InMemorySafeActionStore();
    FakeWithdrawalPort port = new FakeWithdrawalPort(clock);
    SafeErc20ActionService service = service(store, () -> policy(false), port, clock);

    service.draft(operator(), key("cap-one"), draft("40"));
    service.draft(operator(), key("cap-two"), draft("40"));
    SafeActionPolicyViolationException failure =
        assertThrows(
            SafeActionPolicyViolationException.class,
            () -> service.draft(operator(), key("cap-three"), draft("30")));

    assertEquals("CUMULATIVE_AMOUNT_CAP_EXCEEDED", failure.code());
    assertEquals(2, port.prepareCalls.get());
  }

  @Test
  void killSwitchOrPolicyVersionChangeAfterApprovalBlocksTheSignerGate() {
    MutableClock clock = new MutableClock(NOW);
    InMemorySafeActionStore store = new InMemorySafeActionStore();
    FakeWithdrawalPort port = new FakeWithdrawalPort(clock);
    AtomicReference<SafeActionPolicy> current = new AtomicReference<>(policy(false));
    SafeErc20ActionService service = service(store, current::get, port, clock);
    SafeErc20Action pending = service.draft(operator(), key("kill-switch"), draft("20"));
    service.approve(approver(), MERCHANT, pending.id(), pending.approvalPayloadHash());
    current.set(policy(true));

    SafeActionPolicyViolationException failure =
        assertThrows(
            SafeActionPolicyViolationException.class,
            () -> service.execute(operator(), MERCHANT, pending.id()));

    assertEquals("SAFE_ACTION_KILL_SWITCH", failure.code());
    assertEquals(0, port.executeCalls.get());

    current.set(withVersion(policy(false), "safe-v2"));
    SafeActionPolicyViolationException versionFailure =
        assertThrows(
            SafeActionPolicyViolationException.class,
            () -> service.execute(operator(), MERCHANT, pending.id()));
    assertEquals("POLICY_VERSION_CHANGED", versionFailure.code());
    assertEquals(0, port.executeCalls.get());
  }

  @Test
  void approvalExpiryFailsClosedWithoutExecuting() {
    MutableClock clock = new MutableClock(NOW);
    InMemorySafeActionStore store = new InMemorySafeActionStore();
    FakeWithdrawalPort port = new FakeWithdrawalPort(clock);
    SafeErc20ActionService service = service(store, () -> policy(false), port, clock);
    SafeErc20Action pending = service.draft(operator(), key("expiry"), draft("20"));
    clock.advance(Duration.ofMinutes(6));

    assertThrows(
        IllegalStateException.class,
        () ->
            service.approve(
                approver(), MERCHANT, pending.id(), pending.approvalPayloadHash()));
    assertEquals(SafeActionStatus.EXPIRED, store.find(pending.id()).orElseThrow().status());
    assertEquals(0, port.executeCalls.get());
  }

  @Test
  void expiredExecutionLeaseResumesTheSameApprovedPayloadAfterRestart() {
    MutableClock clock = new MutableClock(NOW);
    InMemorySafeActionStore store = new InMemorySafeActionStore();
    FakeWithdrawalPort port = new FakeWithdrawalPort(clock);
    SafeErc20ActionService service = service(store, () -> policy(false), port, clock);
    SafeErc20Action pending = service.draft(operator(), key("lease-recovery"), draft("20"));
    SafeErc20Action approved =
        service.approve(
            approver(), MERCHANT, pending.id(), pending.approvalPayloadHash());
    assertTrue(
        store.acquireExecution(
                approved.id(),
                "crashed-worker",
                clock.instant(),
                clock.instant().plus(Duration.ofSeconds(30)))
            .isPresent());
    clock.advance(Duration.ofSeconds(31));

    SafeErc20Action recovered = service.execute(operator(), MERCHANT, approved.id());

    assertEquals(SafeActionStatus.EXECUTED, recovered.status());
    assertEquals(1, port.executeCalls.get());
    assertEquals(approved.operationId(), recovered.operationId());
    assertEquals(
        approved.preparedTransaction().unsignedPayloadHash(),
        recovered.preparedTransaction().unsignedPayloadHash());
  }

  @Test
  void unsupportedProfileAndDisallowedRecipientAreRejectedBeforePreparation() {
    SafeActionPolicy mainnetLike =
        new SafeActionPolicy(
            "safe-v1", true, false, ChainProfile.DEFAULT, Set.of(CHAIN), Set.of(SIGNER),
            Set.of(TOKEN), Set.of(RECIPIENT), BigInteger.valueOf(50), BigInteger.valueOf(100),
            BigInteger.valueOf(200_000), BigInteger.TEN, BigInteger.valueOf(100),
            Duration.ofMinutes(5), Duration.ofSeconds(30));
    assertEquals(
        "CHAIN_PROFILE_NOT_ALLOWED",
        assertThrows(
                SafeActionPolicyViolationException.class,
                () -> mainnetLike.validateDraft(draft("10")))
            .code());
    assertEquals(
        "RECIPIENT_NOT_ALLOWED",
        assertThrows(
                SafeActionPolicyViolationException.class,
                () ->
                    policy(false)
                        .validateDraft(
                            new SafeErc20TransferDraft(
                                MERCHANT,
                                CHAIN,
                                SIGNER,
                                TOKEN,
                                EvmAddress.parse(
                                    "0x4444444444444444444444444444444444444444"),
                                new AtomicAmount("10"))))
            .code());
    assertEquals(
        "TOKEN_NOT_ALLOWED",
        assertThrows(
                SafeActionPolicyViolationException.class,
                () ->
                    policy(false)
                        .validateDraft(
                            new SafeErc20TransferDraft(
                                MERCHANT,
                                CHAIN,
                                SIGNER,
                                EvmAddress.parse(
                                    "0x5555555555555555555555555555555555555555"),
                                RECIPIENT,
                                new AtomicAmount("10"))))
            .code());
    assertEquals(
        "SIGNER_NOT_ALLOWED",
        assertThrows(
                SafeActionPolicyViolationException.class,
                () ->
                    policy(false)
                        .validateDraft(
                            new SafeErc20TransferDraft(
                                MERCHANT,
                                CHAIN,
                                EvmAddress.parse(
                                    "0x6666666666666666666666666666666666666666"),
                                TOKEN,
                                RECIPIENT,
                                new AtomicAmount("10"))))
            .code());
    SafeActionPolicy explicitMainnet =
        new SafeActionPolicy(
            "safe-v1", true, false, ChainProfile.LOCAL, Set.of(new ChainId(1)), Set.of(SIGNER),
            Set.of(TOKEN), Set.of(RECIPIENT), BigInteger.valueOf(50), BigInteger.valueOf(100),
            BigInteger.valueOf(200_000), BigInteger.TEN, BigInteger.valueOf(100),
            Duration.ofMinutes(5), Duration.ofSeconds(30));
    assertEquals(
        "MAINNET_NOT_ALLOWED",
        assertThrows(
                SafeActionPolicyViolationException.class,
                () ->
                    explicitMainnet.validateDraft(
                        new SafeErc20TransferDraft(
                            MERCHANT,
                            new ChainId(1),
                            SIGNER,
                            TOKEN,
                            RECIPIENT,
                            new AtomicAmount("10"))))
            .code());
  }

  @Test
  void roleSeparationPreventsModelCallerFromApprovingItsOwnAction() {
    MutableClock clock = new MutableClock(NOW);
    InMemorySafeActionStore store = new InMemorySafeActionStore();
    FakeWithdrawalPort port = new FakeWithdrawalPort(clock);
    SafeErc20ActionService service = service(store, () -> policy(false), port, clock);

    assertThrows(
        io.sentinelpay.domain.access.AccessDeniedException.class,
        () -> service.draft(approver(), key("wrong-drafter"), draft("10")));
    SafeErc20Action pending = service.draft(operator(), key("role-separation"), draft("10"));
    assertThrows(
        io.sentinelpay.domain.access.AccessDeniedException.class,
        () ->
            service.approve(
                operator(), MERCHANT, pending.id(), pending.approvalPayloadHash()));
    assertEquals(0, port.executeCalls.get());
  }

  private static SafeErc20ActionService service(
      SafeActionStore store,
      SafeActionPolicyProvider provider,
      SafeActionWithdrawalPort port,
      Clock clock) {
    return new SafeErc20ActionService(
        new DefaultAuthorizationService(), store, provider, port, clock);
  }

  private static SafeActionPolicy policy(boolean killSwitch) {
    return new SafeActionPolicy(
        "safe-v1", true, killSwitch, ChainProfile.LOCAL, Set.of(CHAIN), Set.of(SIGNER),
        Set.of(TOKEN), Set.of(RECIPIENT), BigInteger.valueOf(50), BigInteger.valueOf(100),
        BigInteger.valueOf(200_000), BigInteger.TEN, BigInteger.valueOf(100),
        Duration.ofMinutes(5), Duration.ofSeconds(30));
  }

  private static SafeActionPolicy withVersion(SafeActionPolicy policy, String version) {
    return new SafeActionPolicy(
        version,
        policy.enabled(),
        policy.killSwitch(),
        policy.chainProfile(),
        policy.allowedChains(),
        policy.allowedSigners(),
        policy.allowedTokens(),
        policy.allowedRecipients(),
        policy.maxSingleAmountAtomic(),
        policy.maxCumulativeAmountAtomic(),
        policy.maxGasLimit(),
        policy.maxPriorityFeePerGas(),
        policy.maxFeePerGas(),
        policy.approvalTtl(),
        policy.executionLease());
  }

  private static SafeErc20TransferDraft draft(String amount) {
    return new SafeErc20TransferDraft(
        MERCHANT, CHAIN, SIGNER, TOKEN, RECIPIENT, new AtomicAmount(amount));
  }

  private static IdempotencyKey key(String suffix) {
    return new IdempotencyKey("safe-action-test-" + suffix);
  }

  private static ActorPrincipal operator() {
    return actor("operator", ActorRole.OPS_OPERATOR);
  }

  private static ActorPrincipal approver() {
    return actor("approver", ActorRole.APPROVER);
  }

  private static ActorPrincipal actor(String id, ActorRole role) {
    return new ActorPrincipal(
        id,
        ActorType.HUMAN_OPERATOR,
        Set.of(role),
        Set.of(MERCHANT.value()),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }

  private static String modelJson(String extra) {
    return "{\"actionType\":\"ERC20_TRANSFER\",\"merchantId\":\"demo-merchant\","
        + "\"chainId\":31337,\"signerAddress\":\""
        + SIGNER.canonical()
        + "\",\"tokenAddress\":\""
        + TOKEN.canonical()
        + "\",\"recipient\":\""
        + RECIPIENT.canonical()
        + "\",\"amountAtomic\":\"25\""
        + extra
        + "}";
  }

  private static final class FakeWithdrawalPort implements SafeActionWithdrawalPort {
    private final Clock clock;
    private final AtomicInteger prepareCalls = new AtomicInteger();
    private final AtomicInteger executeCalls = new AtomicInteger();

    private FakeWithdrawalPort(Clock clock) {
      this.clock = clock;
    }

    @Override
    public PreparedSafeWithdrawal prepare(
        ActorPrincipal actor, IdempotencyKey idempotencyKey, SafeErc20TransferDraft draft) {
      prepareCalls.incrementAndGet();
      UUID withdrawalId = UUID.randomUUID();
      var transfer =
          new Erc20TransferRequestFactory()
              .create(draft.tokenAddress(), draft.recipient(), draft.amount());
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
              clock.instant());
      PreparedTransaction transaction =
          PreparedTransaction.create(
              operation.call(),
              BigInteger.valueOf(7),
              BigInteger.valueOf(100_000),
              BigInteger.ONE,
              BigInteger.TWO);
      NonceReservation reservation =
          new NonceReservation(
              UUID.randomUUID(),
              operation.id(),
              draft.chainId(),
              draft.signerAddress(),
              transaction.nonce(),
              clock.instant());
      TransactionAttempt attempt =
          TransactionAttempt.prepared(
              operation.id(), 1, reservation, transaction, null, clock.instant());
      return new PreparedSafeWithdrawal(
          withdrawalId,
          new PreparedTransactionExecution(operation, attempt, transaction),
          new ChainSimulationEvidence(
              BigInteger.valueOf(12), "0x01", "test-rpc", clock.instant()));
    }

    @Override
    public SafeActionWithdrawalOutcome execute(
        ActorPrincipal actor,
        SafeErc20TransferDraft draft,
        UUID withdrawalId,
        UUID operationId,
        String approvedUnsignedPayloadHash) {
      executeCalls.incrementAndGet();
      return new SafeActionWithdrawalOutcome("CONFIRMING", "0x" + "ab".repeat(32));
    }

    @Override
    public void release(
        ActorPrincipal actor,
        SafeErc20TransferDraft draft,
        UUID withdrawalId,
        String failureCode) {}
  }

  private static final class MutableClock extends Clock {
    private Instant current;

    private MutableClock(Instant current) {
      this.current = current;
    }

    private void advance(Duration duration) {
      current = current.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneId.of("UTC");
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return current;
    }
  }
}
