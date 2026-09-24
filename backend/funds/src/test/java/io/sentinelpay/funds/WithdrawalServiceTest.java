package io.sentinelpay.funds;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.BroadcastResult;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.ChainSimulationEvidence;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.chain.transaction.InMemoryTransactionRuntimeStore;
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
import io.sentinelpay.payment.IdempotencyKeyReusedException;
import io.sentinelpay.payment.TransactionRunner;
import io.sentinelpay.reconciliation.InMemoryReconciliationCaseStore;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Hash;

class WithdrawalServiceTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final MerchantId MERCHANT = new MerchantId("demo-merchant");
  private static final EvmAddress TOKEN =
      EvmAddress.parse("0x1000000000000000000000000000000000000001");
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0x2000000000000000000000000000000000000002");
  private static final EvmAddress DESTINATION =
      EvmAddress.parse("0x3000000000000000000000000000000000000003");
  private static final String BLOCK_HASH = "0x" + "ab".repeat(32);

  private final MutableClock clock = new MutableClock(Instant.parse("2026-08-11T00:00:00Z"));
  private final Asset asset = Asset.enabled(CHAIN_ID, TOKEN, 6, "mUSDC");
  private final InMemoryAssetRegistry assets = new InMemoryAssetRegistry();
  private final InMemoryFundsStore funds = new InMemoryFundsStore();
  private final InMemoryWithdrawalStore withdrawals = new InMemoryWithdrawalStore();
  private final InMemoryTransactionRuntimeStore runtime = new InMemoryTransactionRuntimeStore();
  private final InMemoryReconciliationCaseStore reconciliation =
      new InMemoryReconciliationCaseStore();
  private final TestGateway gateway = new TestGateway(clock);
  private WithdrawalService service;

  @BeforeEach
  void setUp() {
    assets.register(asset);
    seedAvailable(BigInteger.valueOf(1_000));
    service = service();
  }

  @Test
  void createIsIdempotentAndAtomicallyFreezesWithoutOverdrawing() {
    var created = service.create(merchantActor(), command("withdrawal-idempotency-0001", "600"));
    var replay = service.create(merchantActor(), command("withdrawal-idempotency-0001", "600"));

    assertTrue(created.created());
    assertEquals(created.withdrawal().id(), replay.withdrawal().id());
    assertEquals(WithdrawalStatus.FUNDS_FROZEN, created.withdrawal().status());
    assertEquals("400", funds.balance(MERCHANT, asset.id()).available().value());
    assertEquals("600", funds.balance(MERCHANT, asset.id()).frozen().value());
    assertEquals(2, funds.findJournalsByMerchant(MERCHANT).size());

    assertThrows(
        IdempotencyKeyReusedException.class,
        () -> service.create(merchantActor(), command("withdrawal-idempotency-0001", "601")));
    assertThrows(
        InsufficientAvailableBalanceException.class,
        () -> service.create(merchantActor(), command("withdrawal-idempotency-0002", "500")));
    assertEquals(1, withdrawals.findByMerchant(MERCHANT).size());
  }

  @Test
  void acceptedTransferSettlesOnlyAfterFinalityAndUsesSharedAttemptRuntime() {
    Withdrawal withdrawal =
        service.create(merchantActor(), command("withdrawal-idempotency-0003", "250"))
            .withdrawal();

    Withdrawal confirming = service.submit(operatorActor(), MERCHANT, withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.CONFIRMING, confirming.status());
    assertEquals(1, runtime.findAttempts(confirming.operationId()).size());
    assertTrue(gateway.lastCalldata.startsWith("0xa9059cbb"));

    gateway.receipt =
        Optional.of(
            new ChainReceipt(confirming.transactionHash(), true, BigInteger.TEN, BLOCK_HASH));
    gateway.latestBlock = BigInteger.TEN;
    service = service();
    service.trackPending();
    assertEquals(
        WithdrawalStatus.CONFIRMING,
        withdrawals.find(withdrawal.id()).orElseThrow().status());
    assertEquals("250", funds.balance(MERCHANT, asset.id()).frozen().value());

    gateway.latestBlock = BigInteger.valueOf(11);
    service.trackPending();
    service.trackPending();
    Withdrawal settled = withdrawals.find(withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.SETTLED, settled.status());
    assertNotNull(settled.settlementJournalId());
    assertEquals("0", funds.balance(MERCHANT, asset.id()).frozen().value());
    assertEquals(3, funds.findJournalsByMerchant(MERCHANT).size());
  }

  @Test
  void safeActionPreparationNeverSignsAndManualSubmissionCannotBypassItsApproval() {
    Withdrawal withdrawal =
        service.createForSafeAction(
                operatorActor(), command("safe-action-withdrawal-0001", "125"))
            .withdrawal();

    PreparedWithdrawalExecution prepared =
        service.prepareSafeAction(operatorActor(), MERCHANT, withdrawal.id());

    assertEquals(0, gateway.signCalls);
    assertEquals(0, gateway.broadcastCalls);
    assertEquals(BigInteger.ZERO, prepared.simulation().blockNumber());
    assertThrows(
        SafeActionApprovalRequiredException.class,
        () -> service.submit(operatorActor(), MERCHANT, withdrawal.id()));
    assertEquals(0, gateway.signCalls);
    assertEquals(0, gateway.broadcastCalls);

    assertThrows(
        IllegalArgumentException.class,
        () ->
            service.executeSafeAction(
                operatorActor(),
                MERCHANT,
                withdrawal.id(),
                prepared.prepared().operation().id(),
                "0x" + "00".repeat(32)));
    assertEquals(0, gateway.signCalls);

    Withdrawal confirming =
        service.executeSafeAction(
                operatorActor(),
                MERCHANT,
                withdrawal.id(),
                prepared.prepared().operation().id(),
                prepared.prepared().transaction().unsignedPayloadHash())
            .orElseThrow();

    assertEquals(WithdrawalStatus.CONFIRMING, confirming.status());
    assertEquals(1, gateway.signCalls);
    assertEquals(1, gateway.broadcastCalls);
  }

  @Test
  void postSimulationChainRejectionUsesNormalFailureAndLedgerReleasePath() {
    Withdrawal withdrawal =
        service.createForSafeAction(
                operatorActor(), command("safe-action-withdrawal-0002", "110"))
            .withdrawal();
    PreparedWithdrawalExecution prepared =
        service.prepareSafeAction(operatorActor(), MERCHANT, withdrawal.id());
    gateway.mode = BroadcastMode.REJECT;

    Withdrawal failed =
        service.executeSafeAction(
                operatorActor(),
                MERCHANT,
                withdrawal.id(),
                prepared.prepared().operation().id(),
                prepared.prepared().transaction().unsignedPayloadHash())
            .orElseThrow();

    assertEquals(WithdrawalStatus.FAILED_RELEASED, failed.status());
    assertEquals("1000", funds.balance(MERCHANT, asset.id()).available().value());
    assertEquals("0", funds.balance(MERCHANT, asset.id()).frozen().value());
    assertEquals(1, gateway.signCalls);
    assertEquals(1, gateway.broadcastCalls);
  }

  @Test
  void safeActionUnknownBroadcastResumesThePersistedApprovedPayload() {
    Withdrawal withdrawal =
        service.createForSafeAction(
                operatorActor(), command("safe-action-withdrawal-0003", "115"))
            .withdrawal();
    PreparedWithdrawalExecution prepared =
        service.prepareSafeAction(operatorActor(), MERCHANT, withdrawal.id());
    gateway.mode = BroadcastMode.UNKNOWN_KNOWN;

    Withdrawal unknown =
        service.executeSafeAction(
                operatorActor(),
                MERCHANT,
                withdrawal.id(),
                prepared.prepared().operation().id(),
                prepared.prepared().transaction().unsignedPayloadHash())
            .orElseThrow();
    assertEquals(WithdrawalStatus.BROADCAST_UNKNOWN, unknown.status());
    assertEquals(1, gateway.signCalls);

    service = service();
    service.trackPending();

    Withdrawal recovered = withdrawals.find(withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.CONFIRMING, recovered.status());
    assertEquals(1, gateway.signCalls);
    assertEquals(1, gateway.broadcastCalls);
    assertEquals(
        prepared.prepared().transaction().unsignedPayloadHash(),
        runtime.findLatestAttempt(recovered.operationId()).orElseThrow().unsignedPayloadHash());
  }

  @Test
  void deterministicNodeRejectionReleasesButUnknownBroadcastDoesNot() {
    Withdrawal rejected =
        service.create(merchantActor(), command("withdrawal-idempotency-0004", "200"))
            .withdrawal();
    gateway.mode = BroadcastMode.REJECT;
    Withdrawal released = service.submit(operatorActor(), MERCHANT, rejected.id()).orElseThrow();
    assertEquals(WithdrawalStatus.FAILED_RELEASED, released.status());
    assertEquals("1000", funds.balance(MERCHANT, asset.id()).available().value());
    assertEquals("0", funds.balance(MERCHANT, asset.id()).frozen().value());

    gateway.mode = BroadcastMode.UNKNOWN;
    Withdrawal unknown =
        service.create(merchantActor(), command("withdrawal-idempotency-0005", "300"))
            .withdrawal();
    unknown = service.submit(operatorActor(), MERCHANT, unknown.id()).orElseThrow();
    assertEquals(WithdrawalStatus.BROADCAST_UNKNOWN, unknown.status());
    assertEquals("300", funds.balance(MERCHANT, asset.id()).frozen().value());
    assertEquals("700", funds.balance(MERCHANT, asset.id()).available().value());
  }

  @Test
  void preSigningFailureAndRevertedReceiptReleaseExactlyOnce() {
    gateway.mode = BroadcastMode.PREPARE_REJECT;
    Withdrawal preSigning =
        service.create(merchantActor(), command("withdrawal-idempotency-0008", "175"))
            .withdrawal();
    Withdrawal released = service.submit(operatorActor(), MERCHANT, preSigning.id()).orElseThrow();
    assertEquals(WithdrawalStatus.FAILED_RELEASED, released.status());
    assertEquals("1000", funds.balance(MERCHANT, asset.id()).available().value());

    gateway.mode = BroadcastMode.ACCEPT;
    Withdrawal reverted =
        service.create(merchantActor(), command("withdrawal-idempotency-0009", "225"))
            .withdrawal();
    Withdrawal confirming = service.submit(operatorActor(), MERCHANT, reverted.id()).orElseThrow();
    gateway.receipt =
        Optional.of(
            new ChainReceipt(confirming.transactionHash(), false, BigInteger.TEN, BLOCK_HASH));
    service.trackPending();
    service.trackPending();

    Withdrawal revertedRelease = withdrawals.find(reverted.id()).orElseThrow();
    assertEquals(WithdrawalStatus.FAILED_RELEASED, revertedRelease.status());
    assertEquals("1000", funds.balance(MERCHANT, asset.id()).available().value());
    assertEquals("0", funds.balance(MERCHANT, asset.id()).frozen().value());
  }

  @Test
  void acceptedButTimedOutBroadcastRecoversByLocalHashAndManualReplacementKeepsNonce() {
    gateway.mode = BroadcastMode.UNKNOWN_KNOWN;
    Withdrawal withdrawal =
        service.create(merchantActor(), command("withdrawal-idempotency-0010", "275"))
            .withdrawal();
    Withdrawal unknown = service.submit(operatorActor(), MERCHANT, withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.BROADCAST_UNKNOWN, unknown.status());

    service = service();
    service.trackPending();
    Withdrawal recovered = withdrawals.find(withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.CONFIRMING, recovered.status());

    gateway.mode = BroadcastMode.ACCEPT;
    Withdrawal replaced = service.replace(operatorActor(), MERCHANT, withdrawal.id()).orElseThrow();
    var attempts = runtime.findAttempts(replaced.operationId());
    assertEquals(2, attempts.size());
    assertEquals(attempts.getFirst().nonce(), attempts.getLast().nonce());
    assertEquals(attempts.getFirst().id(), attempts.getLast().replacesAttemptId());
  }

  @Test
  void unknownAfterTimeoutMovesToReconciliationAndKeepsFrozen() {
    gateway.mode = BroadcastMode.UNKNOWN;
    Withdrawal unknown =
        service.create(merchantActor(), command("withdrawal-idempotency-0006", "400"))
            .withdrawal();
    service.submit(operatorActor(), MERCHANT, unknown.id());

    clock.advance(Duration.ofMinutes(2));
    service.trackPending();

    Withdrawal current = withdrawals.find(unknown.id()).orElseThrow();
    assertEquals(WithdrawalStatus.RECONCILIATION_REQUIRED, current.status());
    assertNotNull(current.reconciliationCaseId());
    assertEquals("400", funds.balance(MERCHANT, asset.id()).frozen().value());
    assertTrue(reconciliation.findOpenByWithdrawalId(unknown.id()).isPresent());
  }

  @Test
  void settledReorgAppendsRestoreAndLeavesFundsFrozenForHumanReconciliation() {
    Withdrawal withdrawal =
        service.create(merchantActor(), command("withdrawal-idempotency-0007", "150"))
            .withdrawal();
    Withdrawal confirming = service.submit(operatorActor(), MERCHANT, withdrawal.id()).orElseThrow();
    gateway.receipt =
        Optional.of(
            new ChainReceipt(confirming.transactionHash(), true, BigInteger.TEN, BLOCK_HASH));
    gateway.latestBlock = BigInteger.valueOf(11);
    service.trackPending();

    ReorgResolution reorg =
        new ReorgResolution(
            CHAIN_ID,
            new BlockHeader(CHAIN_ID, BigInteger.valueOf(9), "0x" + "09".repeat(32), "0x" + "08".repeat(32)),
            List.of(
                new BlockHeader(
                    CHAIN_ID, BigInteger.TEN, BLOCK_HASH, "0x" + "09".repeat(32))),
            BigInteger.TEN);
    assertEquals(1, service.handleReorg(reorg));

    Withdrawal current = withdrawals.find(withdrawal.id()).orElseThrow();
    assertEquals(WithdrawalStatus.RECONCILIATION_REQUIRED, current.status());
    assertNotNull(current.reorgJournalId());
    assertEquals("150", funds.balance(MERCHANT, asset.id()).frozen().value());
    assertEquals("850", funds.balance(MERCHANT, asset.id()).available().value());
    assertEquals(
        current.settlementJournalId(),
        funds.findJournal(current.reorgJournalId()).orElseThrow().originalJournalId());
  }

  private WithdrawalService service() {
    return new WithdrawalService(
        assets,
        funds,
        withdrawals,
        FundsEventRecorder.noop(),
        new DefaultAuthorizationService(),
        runtime,
        gateway,
        SIGNER,
        new WithdrawalPolicy(BigInteger.valueOf(1_000_000)),
        TransactionFeePolicy.conservativeLocalTestnetDefaults(),
        reconciliation,
        TransactionRunner.direct(),
        WithdrawalSettledObserver.noop(),
        2,
        Duration.ofSeconds(30),
        clock);
  }

  private CreateWithdrawalCommand command(String idempotencyKey, String amount) {
    return new CreateWithdrawalCommand(
        MERCHANT,
        new IdempotencyKey(idempotencyKey),
        CHAIN_ID,
        TOKEN,
        DESTINATION,
        new AtomicAmount(amount));
  }

  private void seedAvailable(BigInteger amount) {
    Instant now = clock.instant();
    UUID journalId = UUID.randomUUID();
    funds.appendJournal(
        new LedgerJournal(
            journalId,
            MERCHANT,
            asset.id(),
            LedgerJournalType.DEPOSIT_CREDIT,
            "test-seed:" + journalId,
            null,
            now,
            List.of(
                new LedgerEntry(
                    UUID.randomUUID(),
                    journalId,
                    asset.id(),
                    LedgerAccountType.ASSET_CLEARING,
                    null,
                    LedgerDirection.DEBIT,
                    AtomicAmount.of(amount),
                    now),
                new LedgerEntry(
                    UUID.randomUUID(),
                    journalId,
                    asset.id(),
                    LedgerAccountType.MERCHANT_AVAILABLE,
                    MERCHANT,
                    LedgerDirection.CREDIT,
                    AtomicAmount.of(amount),
                    now))));
  }

  private static ActorPrincipal merchantActor() {
    return actor("merchant-api", ActorType.SERVICE_ACCOUNT, ActorRole.MERCHANT_API);
  }

  private static ActorPrincipal operatorActor() {
    return actor("ops-operator", ActorType.HUMAN_OPERATOR, ActorRole.OPS_OPERATOR);
  }

  private static ActorPrincipal actor(String id, ActorType type, ActorRole role) {
    return new ActorPrincipal(
        id,
        type,
        Set.of(role),
        Set.of(MERCHANT.value()),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }

  private enum BroadcastMode {
    ACCEPT,
    UNKNOWN,
    UNKNOWN_KNOWN,
    PREPARE_REJECT,
    REJECT
  }

  private static final class TestGateway implements ChainGateway {
    private final Clock clock;
    private BroadcastMode mode = BroadcastMode.ACCEPT;
    private Optional<ChainReceipt> receipt = Optional.empty();
    private BigInteger latestBlock = BigInteger.ZERO;
    private String lastCalldata;
    private int signCalls;
    private int broadcastCalls;

    private TestGateway(Clock clock) {
      this.clock = clock;
    }

    @Override
    public BigInteger pendingNonce(ChainId chainId, EvmAddress signerAddress) {
      return BigInteger.valueOf(7);
    }

    @Override
    public PreparedTransaction prepare(
        TransactionCall call, BigInteger nonce, TransactionFeePolicy feePolicy) {
      if (mode == BroadcastMode.PREPARE_REJECT) {
        throw new ChainGatewayException("PRE_SIGNING_REJECTED", "simulated pre-signing rejection");
      }
      lastCalldata = call.calldata();
      return PreparedTransaction.create(
          call,
          nonce,
          BigInteger.valueOf(100_000),
          BigInteger.ONE.max(feePolicy.minPriorityFeePerGas()),
          BigInteger.TWO.max(feePolicy.minFeePerGas()));
    }

    @Override
    public SignedTransaction sign(PreparedTransaction transaction) {
      signCalls++;
      String raw = "0x" + Hash.sha3String(transaction.unsignedPayloadHash()).substring(2);
      return new SignedTransaction(transaction, raw, new TransactionHash(Hash.sha3(raw)));
    }

    @Override
    public BroadcastResult broadcast(SignedTransaction transaction) {
      broadcastCalls++;
      return switch (mode) {
        case ACCEPT ->
            new BroadcastResult(transaction.transactionHash(), "test-rpc", clock.instant());
        case UNKNOWN, UNKNOWN_KNOWN ->
            throw new ChainGatewayException(
                "BROADCAST_UNKNOWN", "simulated timeout", true);
        case PREPARE_REJECT -> throw new AssertionError("prepare must reject before broadcast");
        case REJECT ->
            throw new ChainGatewayException("RPC_REJECTED", "simulated node rejection");
      };
    }

    @Override
    public boolean transactionKnown(TransactionHash transactionHash) {
      return mode == BroadcastMode.ACCEPT || mode == BroadcastMode.UNKNOWN_KNOWN;
    }

    @Override
    public Optional<ChainReceipt> findReceipt(TransactionHash transactionHash) {
      return receipt;
    }

    @Override
    public BigInteger latestBlockNumber(ChainId chainId) {
      return latestBlock;
    }

    @Override
    public ChainSimulationEvidence simulate(PreparedTransaction transaction) {
      return new ChainSimulationEvidence(
          latestBlock, "0x01", "test-rpc", clock.instant());
    }
  }

  private static final class MutableClock extends Clock {
    private Instant instant;

    private MutableClock(Instant instant) {
      this.instant = instant;
    }

    void advance(Duration duration) {
      instant = instant.plus(duration);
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
      return instant;
    }
  }
}
