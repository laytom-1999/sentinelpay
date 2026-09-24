package io.sentinelpay.chain.transaction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.BroadcastResult;
import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.chain.gateway.SignedTransaction;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.Hash;

class TransactionExecutionServiceTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress SIGNER =
      EvmAddress.parse("0x1111111111111111111111111111111111111111");
  private static final EvmAddress TARGET =
      EvmAddress.parse("0x2222222222222222222222222222222222222222");
  private static final Instant NOW = Instant.parse("2026-08-10T00:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final TransactionFeePolicy POLICY =
      new TransactionFeePolicy(
          BigInteger.valueOf(500_000),
          BigInteger.TEN,
          BigInteger.valueOf(1_000),
          BigInteger.valueOf(100),
          BigInteger.valueOf(10_000));

  @Test
  void persistsPreparedAndSignedEvidenceBeforeEachExternalSideEffect() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();

    TransactionExecutionResult result =
        new TransactionExecutionService(store, gateway, CLOCK).execute(operation, POLICY);

    assertEquals(TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED, result.outcome());
    assertTrue(gateway.preparedWasDurableBeforeSign);
    assertTrue(gateway.signedWasDurableBeforeBroadcast);
    assertEquals(BigInteger.valueOf(41), result.attempt().nonce());
    assertNotNull(result.attempt().rawTransaction());
  }

  @Test
  void preparationPersistsTheExactUnsignedPayloadWithoutSigningOrBroadcasting() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);

    PreparedTransactionExecution prepared = runtime.prepare(operation, POLICY);

    assertEquals(TransactionAttemptStatus.PREPARED, prepared.attempt().status());
    assertEquals(
        prepared.transaction().unsignedPayloadHash(), prepared.attempt().unsignedPayloadHash());
    assertEquals(0, gateway.signCalls);
    assertTrue(gateway.broadcastPayloads.isEmpty());
    assertEquals(1, gateway.nonceCalls);
  }

  @Test
  void preparedExecutionRequiresTheExactPersistedUnsignedPayloadHash() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);
    PreparedTransactionExecution prepared = runtime.prepare(operation, POLICY);

    IllegalArgumentException mismatch =
        assertThrows(
            IllegalArgumentException.class,
            () -> runtime.executePrepared(operation.id(), "0x" + "00".repeat(32)));

    assertEquals("Unsigned transaction payload hash does not match approval", mismatch.getMessage());
    assertEquals(0, gateway.signCalls);
    assertTrue(gateway.broadcastPayloads.isEmpty());

    TransactionExecutionResult result =
        runtime.executePrepared(operation.id(), prepared.transaction().unsignedPayloadHash());

    assertEquals(TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED, result.outcome());
    assertEquals(1, gateway.signCalls);
    assertEquals(1, gateway.broadcastPayloads.size());
  }

  @Test
  void safeOperationCannotUseTheOrdinaryExecuteOrReplacementPaths() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    TransactionOperation ordinary = operation(UUID.randomUUID());
    TransactionOperation safe =
        TransactionOperation.createWithId(
            ordinary.id(),
            ordinary.aggregateType(),
            ordinary.aggregateId(),
            ordinary.merchantId(),
            TransactionOperationType.SAFE_ERC20_TRANSFER,
            ordinary.call(),
            NOW);
    gateway.operationId = safe.id();
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);

    assertThrows(IllegalStateException.class, () -> runtime.execute(safe, POLICY));
    PreparedTransactionExecution prepared = runtime.prepare(safe, POLICY);
    assertThrows(IllegalStateException.class, () -> runtime.replace(safe.id(), POLICY));
    assertEquals(0, gateway.signCalls);
    assertTrue(gateway.broadcastPayloads.isEmpty());

    runtime.executePrepared(safe.id(), prepared.transaction().unsignedPayloadHash());
    assertEquals(1, gateway.signCalls);
  }

  @Test
  void restartAfterSignedCrashRebroadcastsTheExactBytesWithoutResigningOrAllocatingNonce() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    gateway.crashAfterSignedPersistence = true;
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();
    TransactionExecutionService first = new TransactionExecutionService(store, gateway, CLOCK);

    assertThrows(IllegalStateException.class, () -> first.execute(operation, POLICY));
    TransactionAttempt signed = store.findLatestAttempt(operation.id()).orElseThrow();
    assertEquals(TransactionAttemptStatus.SIGNED, signed.status());
    String persistedBytes = signed.rawTransaction();

    gateway.crashAfterSignedPersistence = false;
    TransactionExecutionResult recovered =
        new TransactionExecutionService(store, gateway, CLOCK).execute(operation, POLICY);

    assertEquals(TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED, recovered.outcome());
    assertEquals(1, gateway.signCalls);
    assertEquals(2, gateway.nonceCalls);
    assertEquals(persistedBytes, gateway.broadcastPayloads.getLast());
    assertEquals(1, store.findAttempts(operation.id()).size());
  }

  @Test
  void restartAfterPreparedCrashSignsThePersistedIntentWithoutAllocatingAnotherNonce() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    gateway.crashDuringSign = true;
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();

    assertThrows(
        IllegalStateException.class,
        () -> new TransactionExecutionService(store, gateway, CLOCK).execute(operation, POLICY));
    assertEquals(
        TransactionAttemptStatus.PREPARED,
        store.findLatestAttempt(operation.id()).orElseThrow().status());

    gateway.crashDuringSign = false;
    TransactionExecutionResult recovered =
        new TransactionExecutionService(store, gateway, CLOCK).execute(operation, POLICY);

    assertEquals(TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED, recovered.outcome());
    assertEquals(1, gateway.nonceCalls);
    assertEquals(2, gateway.signCalls);
    assertTrue(gateway.preparedWasDurableBeforeSign);
  }

  @Test
  void unknownBroadcastRecoversByLocalHashWithoutASecondBroadcast() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    gateway.broadcastUnknown = true;
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);

    TransactionExecutionResult unknown = runtime.execute(operation, POLICY);
    assertEquals(TransactionExecutionResult.Outcome.BROADCAST_UNKNOWN, unknown.outcome());
    int broadcastsBeforeRecovery = gateway.broadcastPayloads.size();
    gateway.broadcastUnknown = false;
    gateway.known = true;

    TransactionExecutionResult recovered =
        new TransactionExecutionService(store, gateway, CLOCK).execute(operation, POLICY);

    assertEquals(TransactionExecutionResult.Outcome.BROADCAST_ACCEPTED, recovered.outcome());
    assertEquals(broadcastsBeforeRecovery, gateway.broadcastPayloads.size());
    assertEquals(1, gateway.signCalls);
    assertEquals(1, gateway.nonceCalls);
  }

  @Test
  void unknownBroadcastRecoversAsConfirmedFromPersistedLocalHashReceipt() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    gateway.broadcastUnknown = true;
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);

    TransactionExecutionResult unknown = runtime.execute(operation, POLICY);
    gateway.broadcastUnknown = false;
    gateway.receipt =
        Optional.of(
            new ChainReceipt(
                unknown.attempt().transactionHash(),
                true,
                BigInteger.valueOf(100),
                "0x" + "ab".repeat(32)));

    TransactionExecutionResult recovered =
        new TransactionExecutionService(store, gateway, CLOCK).execute(operation, POLICY);

    assertEquals(TransactionExecutionResult.Outcome.CONFIRMED, recovered.outcome());
    assertEquals(TransactionAttemptStatus.CONFIRMED, recovered.attempt().status());
    assertEquals(1, gateway.broadcastPayloads.size());
    assertEquals(1, gateway.signCalls);
  }

  @Test
  void consumedNonceWithoutHashEvidenceStaysUnknownAndDoesNotRebroadcast() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    gateway.broadcastUnknown = true;
    TransactionOperation operation = operation(UUID.randomUUID());
    gateway.operationId = operation.id();
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);

    runtime.execute(operation, POLICY);
    gateway.broadcastUnknown = false;
    gateway.pendingNonce = BigInteger.valueOf(42);

    TransactionExecutionResult unresolved =
        new TransactionExecutionService(store, gateway, CLOCK).execute(operation, POLICY);

    assertEquals(TransactionExecutionResult.Outcome.BROADCAST_UNKNOWN, unresolved.outcome());
    assertEquals("NONCE_ALREADY_CONSUMED", unresolved.attempt().failureCode());
    assertEquals(1, gateway.broadcastPayloads.size());
  }

  @Test
  void explicitReplacementRetainsHistoryAndBumpsFeesOnTheSameNonce() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);
    TransactionOperation requested = operation(UUID.randomUUID());
    gateway.operationId = requested.id();

    TransactionAttempt original = runtime.execute(requested, POLICY).attempt();
    TransactionAttempt replacement = runtime.replace(original.operationId(), POLICY).attempt();
    List<TransactionAttempt> attempts = store.findAttempts(original.operationId());

    assertEquals(2, attempts.size());
    assertEquals(original.id(), replacement.replacesAttemptId());
    assertEquals(original.nonce(), replacement.nonce());
    assertNotEquals(original.transactionHash(), replacement.transactionHash());
    assertEquals(BigInteger.valueOf(12), replacement.maxPriorityFeePerGas());
    assertEquals(BigInteger.valueOf(113), replacement.maxFeePerGas());
  }

  @Test
  void replacementIsRejectedWhenTheRequiredBumpExceedsPolicyCaps() {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    RecordingGateway gateway = new RecordingGateway(store);
    TransactionExecutionService runtime = new TransactionExecutionService(store, gateway, CLOCK);
    TransactionFeePolicy capped =
        new TransactionFeePolicy(
            BigInteger.valueOf(500_000),
            BigInteger.TEN,
            BigInteger.TEN,
            BigInteger.valueOf(100),
            BigInteger.valueOf(100));
    TransactionOperation requested = operation(UUID.randomUUID());
    gateway.operationId = requested.id();
    TransactionAttempt original = runtime.execute(requested, capped).attempt();

    assertThrows(
        IllegalArgumentException.class, () -> runtime.replace(original.operationId(), capped));
    assertEquals(1, store.findAttempts(original.operationId()).size());
  }

  @Test
  void concurrentReservationsAreUniqueForOneSigner() throws Exception {
    InMemoryTransactionRuntimeStore store = new InMemoryTransactionRuntimeStore();
    List<TransactionOperation> operations =
        java.util.stream.IntStream.range(0, 20)
            .mapToObj(ignored -> store.createOrGetOperation(operation(UUID.randomUUID())))
            .toList();
    List<Callable<BigInteger>> work =
        operations.stream()
            .<Callable<BigInteger>>map(
                operation ->
                    () ->
                        store.reserveNonce(
                                operation.id(), CHAIN_ID, SIGNER, BigInteger.valueOf(41), NOW)
                            .nonce())
            .toList();

    List<BigInteger> nonces = new ArrayList<>();
    try (var executor = Executors.newFixedThreadPool(8)) {
      for (var result : executor.invokeAll(work)) {
        nonces.add(result.get());
      }
    }

    assertEquals(20, new HashSet<>(nonces).size());
    assertEquals(BigInteger.valueOf(41), nonces.stream().min(BigInteger::compareTo).orElseThrow());
    assertEquals(BigInteger.valueOf(60), nonces.stream().max(BigInteger::compareTo).orElseThrow());
  }

  private static TransactionOperation operation(UUID aggregateId) {
    return TransactionOperation.create(
        "TEST",
        aggregateId,
        new MerchantId("demo-merchant"),
        TransactionOperationType.ERC20_TRANSFER,
        new TransactionCall(CHAIN_ID, SIGNER, TARGET, BigInteger.ZERO, "0x1234"),
        NOW);
  }

  private static final class RecordingGateway implements ChainGateway {
    private final InMemoryTransactionRuntimeStore store;
    private final List<String> broadcastPayloads = new ArrayList<>();
    private int nonceCalls;
    private int signCalls;
    private boolean preparedWasDurableBeforeSign;
    private boolean signedWasDurableBeforeBroadcast;
    private boolean crashAfterSignedPersistence;
    private boolean crashDuringSign;
    private boolean broadcastUnknown;
    private boolean known;
    private UUID operationId;
    private BigInteger pendingNonce = BigInteger.valueOf(41);
    private Optional<ChainReceipt> receipt = Optional.empty();

    private RecordingGateway(InMemoryTransactionRuntimeStore store) {
      this.store = store;
    }

    @Override
    public BigInteger pendingNonce(ChainId chainId, EvmAddress signerAddress) {
      nonceCalls++;
      return pendingNonce;
    }

    @Override
    public PreparedTransaction prepare(
        TransactionCall call, BigInteger nonce, TransactionFeePolicy feePolicy) {
      return PreparedTransaction.create(
          call,
          nonce,
          BigInteger.valueOf(100_000),
          feePolicy.minPriorityFeePerGas(),
          feePolicy.minFeePerGas());
    }

    @Override
    public SignedTransaction sign(PreparedTransaction transaction) {
      signCalls++;
      preparedWasDurableBeforeSign =
          store.findLatestAttempt(operationId).orElseThrow().status()
              == TransactionAttemptStatus.PREPARED;
      if (crashDuringSign) {
        throw new IllegalStateException("simulated crash during signing");
      }
      String raw =
          "0x"
              + String.format(
                  "%064x",
                  transaction.nonce().multiply(BigInteger.valueOf(100_000))
                      .add(transaction.maxPriorityFeePerGas().multiply(BigInteger.valueOf(100)))
                      .add(transaction.maxFeePerGas()));
      return new SignedTransaction(transaction, raw, new TransactionHash(Hash.sha3(raw)));
    }

    @Override
    public BroadcastResult broadcast(SignedTransaction transaction) {
      TransactionAttempt persisted =
          store.findLatestAttempt(operationId).orElseThrow();
      signedWasDurableBeforeBroadcast =
          persisted.status() == TransactionAttemptStatus.SIGNED
              && transaction.rawTransaction().equals(persisted.rawTransaction());
      broadcastPayloads.add(transaction.rawTransaction());
      if (crashAfterSignedPersistence) {
        throw new IllegalStateException("simulated process crash");
      }
      if (broadcastUnknown) {
        throw new ChainGatewayException(
            "BROADCAST_UNKNOWN", "simulated transport timeout", true);
      }
      return new BroadcastResult(transaction.transactionHash(), "test-rpc", NOW);
    }

    @Override
    public boolean transactionKnown(TransactionHash transactionHash) {
      return known;
    }

    @Override
    public Optional<ChainReceipt> findReceipt(TransactionHash transactionHash) {
      return receipt;
    }

    @Override
    public BigInteger latestBlockNumber(ChainId chainId) {
      return BigInteger.ZERO;
    }

  }
}
