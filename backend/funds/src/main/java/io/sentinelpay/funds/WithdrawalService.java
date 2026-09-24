package io.sentinelpay.funds;

import io.sentinelpay.chain.gateway.ChainGateway;
import io.sentinelpay.chain.gateway.ChainGatewayException;
import io.sentinelpay.chain.gateway.ChainReceipt;
import io.sentinelpay.chain.gateway.Erc20TransferRequestFactory;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.gateway.TransactionFeePolicy;
import io.sentinelpay.chain.indexer.ReorgResolution;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionExecutionResult;
import io.sentinelpay.chain.transaction.TransactionExecutionService;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.event.OutboxEventType;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.payment.IdempotencyKeyReusedException;
import io.sentinelpay.payment.TransactionRunner;
import io.sentinelpay.reconciliation.ReconciliationCase;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import io.sentinelpay.reconciliation.ReconciliationReason;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Local/testnet ERC20 withdrawal orchestration. It freezes first, delegates every nonce/sign/send
 * side effect to the shared transaction runtime, and never releases an unknown broadcast.
 */
public final class WithdrawalService {
  private static final String AGGREGATE_TYPE = "WITHDRAWAL";
  private static final String SYSTEM_ACTOR = "system:withdrawal-worker";

  private final AssetRegistry assets;
  private final FundsStore funds;
  private final WithdrawalStore withdrawals;
  private final FundsEventRecorder events;
  private final AuthorizationService authorization;
  private final TransactionRuntimeStore runtimeStore;
  private final TransactionExecutionService runtime;
  private final ChainGateway gateway;
  private final Erc20TransferRequestFactory transferFactory;
  private final EvmAddress signerAddress;
  private final WithdrawalPolicy policy;
  private final TransactionFeePolicy feePolicy;
  private final ReconciliationCaseStore reconciliationCases;
  private final TransactionRunner transactions;
  private final WithdrawalSettledObserver settledObserver;
  private final int finalityConfirmations;
  private final Duration receiptTimeout;
  private final Clock clock;

  public WithdrawalService(
      AssetRegistry assets,
      FundsStore funds,
      WithdrawalStore withdrawals,
      FundsEventRecorder events,
      AuthorizationService authorization,
      TransactionRuntimeStore runtimeStore,
      ChainGateway gateway,
      EvmAddress signerAddress,
      WithdrawalPolicy policy,
      TransactionFeePolicy feePolicy,
      ReconciliationCaseStore reconciliationCases,
      TransactionRunner transactions,
      WithdrawalSettledObserver settledObserver,
      int finalityConfirmations,
      Duration receiptTimeout,
      Clock clock) {
    this.assets = Objects.requireNonNull(assets, "Asset registry must not be null");
    this.funds = Objects.requireNonNull(funds, "Funds store must not be null");
    this.withdrawals = Objects.requireNonNull(withdrawals, "Withdrawal store must not be null");
    this.events = Objects.requireNonNull(events, "Funds event recorder must not be null");
    this.authorization = Objects.requireNonNull(authorization, "Authorization must not be null");
    this.runtimeStore =
        Objects.requireNonNull(runtimeStore, "Transaction runtime store must not be null");
    this.gateway = Objects.requireNonNull(gateway, "Chain gateway must not be null");
    this.runtime = new TransactionExecutionService(runtimeStore, gateway, clock);
    this.transferFactory = new Erc20TransferRequestFactory();
    this.signerAddress = Objects.requireNonNull(signerAddress, "Signer address must not be null");
    this.policy = Objects.requireNonNull(policy, "Withdrawal policy must not be null");
    this.feePolicy = Objects.requireNonNull(feePolicy, "Fee policy must not be null");
    this.reconciliationCases =
        Objects.requireNonNull(reconciliationCases, "Reconciliation store must not be null");
    this.transactions = Objects.requireNonNull(transactions, "Transaction runner must not be null");
    this.settledObserver =
        Objects.requireNonNull(settledObserver, "Settlement observer must not be null");
    if (finalityConfirmations <= 0) {
      throw new IllegalArgumentException("Finality confirmations must be positive");
    }
    this.finalityConfirmations = finalityConfirmations;
    this.receiptTimeout = Objects.requireNonNull(receiptTimeout, "Receipt timeout must not be null");
    if (receiptTimeout.isZero() || receiptTimeout.isNegative()) {
      throw new IllegalArgumentException("Receipt timeout must be positive");
    }
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
  }

  public WithdrawalCreationResult create(
      ActorPrincipal actor, CreateWithdrawalCommand command) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(command, "Withdrawal command must not be null");
    authorization.authorize(
        actor, command.merchantId().value(), AccessAction.CREATE_WITHDRAWAL);
    return createAuthorized(command);
  }

  /** Creates and freezes a withdrawal owned by the dedicated safe-action workflow. */
  public WithdrawalCreationResult createForSafeAction(
      ActorPrincipal actor, CreateWithdrawalCommand command) {
    Objects.requireNonNull(actor, "Actor must not be null");
    Objects.requireNonNull(command, "Withdrawal command must not be null");
    authorization.authorize(
        actor, command.merchantId().value(), AccessAction.DRAFT_SAFE_ACTION);
    return createAuthorized(command);
  }

  private WithdrawalCreationResult createAuthorized(CreateWithdrawalCommand command) {
    Asset asset =
        assets
            .find(command.chainId(), command.tokenAddress())
            .filter(Asset::enabled)
            .orElseThrow(
                () ->
                    new WithdrawalPolicyViolationException(
                        "ASSET_NOT_ALLOWED", "The withdrawal asset is not allow-listed"));
    policy.validate(asset, command.amount(), command.destination());
    RequestHash requestHash = RequestHash.sha256OfCanonicalUtf8(canonicalRequest(command));
    Instant now = clock.instant();
    Withdrawal candidate =
        Withdrawal.requested(
            UUID.randomUUID(),
            command.merchantId(),
            command.idempotencyKey(),
            requestHash,
            asset,
            command.destination(),
            command.amount(),
            now);

    Optional<Withdrawal> replay =
        withdrawals.findByIdempotencyKey(command.merchantId(), command.idempotencyKey());
    if (replay.isPresent()) {
      return replayResult(replay.orElseThrow(), requestHash);
    }
    return withdrawals.withBalanceLock(
        candidate.merchantId(),
        candidate.assetId(),
        () ->
            transactions.required(
                () -> {
                  Optional<Withdrawal> concurrent =
                      withdrawals.findByIdempotencyKey(
                          command.merchantId(), command.idempotencyKey());
                  if (concurrent.isPresent()) {
                    return replayResult(concurrent.orElseThrow(), requestHash);
                  }
                  if (funds
                          .balance(candidate.merchantId(), candidate.assetId())
                          .available()
                          .asBigInteger()
                          .compareTo(candidate.amount().asBigInteger())
                      < 0) {
                    throw new InsufficientAvailableBalanceException();
                  }
                  Optional<Withdrawal> existing = withdrawals.insertIfAbsent(candidate);
                  if (existing.isPresent()) {
                    return replayResult(existing.orElseThrow(), requestHash);
                  }
                  events.recordWithdrawal(
                      candidate, OutboxEventType.WITHDRAWAL_REQUESTED_V1, now);
                  LedgerJournal freeze = LedgerJournal.withdrawalFreeze(candidate, now);
                  funds.appendJournal(freeze);
                  Withdrawal frozen = candidate.frozen(freeze.id(), now);
                  withdrawals.save(frozen);
                  events.recordJournal(
                      frozen, freeze, OutboxEventType.LEDGER_JOURNAL_POSTED_V1, now);
                  events.recordWithdrawal(
                      frozen, OutboxEventType.WITHDRAWAL_FUNDS_FROZEN_V1, now);
                  return new WithdrawalCreationResult(frozen, true);
                }));
  }

  public Optional<Withdrawal> find(
      ActorPrincipal actor, MerchantId merchantId, UUID withdrawalId) {
    authorization.authorize(actor, merchantId.value(), AccessAction.READ_FUNDS);
    return withdrawals
        .find(withdrawalId)
        .filter(withdrawal -> withdrawal.merchantId().equals(merchantId));
  }

  public List<Withdrawal> list(ActorPrincipal actor, MerchantId merchantId) {
    authorization.authorize(actor, merchantId.value(), AccessAction.READ_FUNDS);
    return withdrawals.findByMerchant(merchantId);
  }

  /** Reserves a nonce, persists the exact unsigned ERC20 transfer, and simulates it without signing. */
  public PreparedWithdrawalExecution prepareSafeAction(
      ActorPrincipal actor, MerchantId merchantId, UUID withdrawalId) {
    authorization.authorize(actor, merchantId.value(), AccessAction.DRAFT_SAFE_ACTION);
    if (!gateway.submissionEnabled()) {
      throw new ChainGatewayException(
          "CHAIN_SUBMISSION_DISABLED", "Chain submission is disabled for the active profile");
    }
    Withdrawal withdrawal =
        withdrawals
            .find(withdrawalId)
            .filter(candidate -> candidate.merchantId().equals(merchantId))
            .orElseThrow(() -> new IllegalArgumentException("Unknown withdrawal"));
    if (withdrawal.status() != WithdrawalStatus.FUNDS_FROZEN) {
      throw new InvalidWithdrawalStateException(
          withdrawal.status(), WithdrawalStatus.FUNDS_FROZEN);
    }
    Asset asset = assets.findById(withdrawal.assetId()).orElseThrow();
    policy.validate(asset, withdrawal.amount(), withdrawal.destination());
    TransactionOperation operation = safeOperation(withdrawal, asset);
    var prepared = runtime.prepare(operation, feePolicy);
    var simulation = gateway.simulate(prepared.transaction());
    return new PreparedWithdrawalExecution(withdrawal, prepared, simulation);
  }

  /**
   * Independent signing boundary for a safe action. The exact approved payload hash is verified
   * before the withdrawal is made visible to the ordinary tracking worker.
   */
  public Optional<Withdrawal> executeSafeAction(
      ActorPrincipal actor,
      MerchantId merchantId,
      UUID withdrawalId,
      UUID operationId,
      String approvedUnsignedPayloadHash) {
    authorization.authorize(actor, merchantId.value(), AccessAction.EXECUTE_SAFE_ACTION);
    if (!gateway.submissionEnabled()) {
      throw new ChainGatewayException(
          "CHAIN_SUBMISSION_DISABLED", "Chain submission is disabled for the active profile");
    }
    Optional<Withdrawal> found =
        withdrawals
            .find(withdrawalId)
            .filter(withdrawal -> withdrawal.merchantId().equals(merchantId));
    found.ifPresent(
        withdrawal -> {
          TransactionOperation operation =
              runtimeStore
                  .findOperation(operationId)
                  .filter(
                      candidate ->
                          candidate.aggregateType().equals(AGGREGATE_TYPE)
                              && candidate.aggregateId().equals(withdrawal.id())
                              && candidate.type()
                                  == TransactionOperationType.SAFE_ERC20_TRANSFER)
                  .orElseThrow(() -> new IllegalArgumentException("Safe action operation mismatch"));
          TransactionAttempt attempt =
              runtimeStore
                  .findLatestAttempt(operation.id())
                  .orElseThrow(() -> new IllegalStateException("Safe action is not prepared"));
          if (!attempt.unsignedPayloadHash().equals(approvedUnsignedPayloadHash)) {
            throw new IllegalArgumentException(
                "Unsigned transaction payload hash does not match approval");
          }
          if (withdrawal.status() == WithdrawalStatus.CONFIRMING
              || withdrawal.status() == WithdrawalStatus.SETTLED
              || withdrawal.status() == WithdrawalStatus.FAILED_RELEASED
              || withdrawal.status() == WithdrawalStatus.RECONCILIATION_REQUIRED) {
            return;
          }
          Withdrawal pending = markSubmissionPending(withdrawal.id(), operation.id());
          try {
            applyExecutionResult(
                pending.id(), runtime.executePrepared(operation.id(), approvedUnsignedPayloadHash));
          } catch (ChainGatewayException exception) {
            if (exception.broadcastUnknown()) {
              TransactionAttempt latest =
                  runtimeStore.findLatestAttempt(operation.id()).orElseThrow();
              if (latest.transactionHash() != null) {
                markBroadcastUnknown(pending.id(), latest, exception.code());
              } else {
                requireReconciliation(
                    pending.id(),
                    ReconciliationReason.WITHDRAWAL_CHAIN_UNCERTAIN,
                    "safe-action-broadcast-unknown-without-local-hash:" + exception.code(),
                    false);
              }
            } else {
              release(pending.id(), exception.code());
            }
          }
        });
    return found.map(withdrawal -> withdrawals.find(withdrawal.id()).orElseThrow());
  }

  public void releaseSafeAction(
      ActorPrincipal actor, MerchantId merchantId, UUID withdrawalId, String failureCode) {
    authorization.authorize(actor, merchantId.value(), AccessAction.EXECUTE_SAFE_ACTION);
    Withdrawal withdrawal =
        withdrawals
            .find(withdrawalId)
            .filter(candidate -> candidate.merchantId().equals(merchantId))
            .orElseThrow(() -> new IllegalArgumentException("Unknown withdrawal"));
    if (withdrawal.status() == WithdrawalStatus.FUNDS_FROZEN) {
      release(withdrawal.id(), failureCode);
    }
  }

  public Optional<Withdrawal> submit(
      ActorPrincipal actor, MerchantId merchantId, UUID withdrawalId) {
    authorization.authorize(actor, merchantId.value(), AccessAction.SUBMIT_WITHDRAWAL);
    if (!gateway.submissionEnabled()) {
      throw new ChainGatewayException(
          "CHAIN_SUBMISSION_DISABLED", "Chain submission is disabled for the active profile");
    }
    Optional<Withdrawal> found =
        withdrawals
            .find(withdrawalId)
            .filter(withdrawal -> withdrawal.merchantId().equals(merchantId));
    found.ifPresent(this::rejectSafeActionApprovalBypass);
    found.ifPresent(this::executeOrResume);
    return found.map(withdrawal -> withdrawals.find(withdrawal.id()).orElseThrow());
  }

  /** Explicit operator replacement; fee bump remains bounded by the shared fee policy. */
  public Optional<Withdrawal> replace(
      ActorPrincipal actor, MerchantId merchantId, UUID withdrawalId) {
    authorization.authorize(actor, merchantId.value(), AccessAction.SUBMIT_WITHDRAWAL);
    if (!gateway.submissionEnabled()) {
      throw new ChainGatewayException(
          "CHAIN_SUBMISSION_DISABLED", "Chain submission is disabled for the active profile");
    }
    Optional<Withdrawal> found =
        withdrawals
            .find(withdrawalId)
            .filter(withdrawal -> withdrawal.merchantId().equals(merchantId));
    found.ifPresent(this::rejectSafeActionApprovalBypass);
    found.ifPresent(
        withdrawal -> {
          if (withdrawal.operationId() == null
              || (withdrawal.status() != WithdrawalStatus.CONFIRMING
                  && withdrawal.status() != WithdrawalStatus.BROADCAST_UNKNOWN)) {
            throw new InvalidWithdrawalStateException(
                withdrawal.status(), WithdrawalStatus.SUBMISSION_PENDING);
          }
          applyExecutionResult(withdrawal.id(), runtime.replace(withdrawal.operationId(), feePolicy));
        });
    return found.map(withdrawal -> withdrawals.find(withdrawal.id()).orElseThrow());
  }

  /** Worker entry point; each item is independently idempotent and restart safe. */
  public int trackPending() {
    int changed = 0;
    for (Withdrawal withdrawal : withdrawals.findTrackable()) {
      WithdrawalStatus before = withdrawal.status();
      progress(withdrawal);
      WithdrawalStatus after = withdrawals.find(withdrawal.id()).orElseThrow().status();
      if (after != before) {
        changed++;
      }
    }
    return changed;
  }

  public int handleReorg(ReorgResolution reorg) {
    Set<String> orphanedHashes =
        reorg.orphanedBlocks().stream()
            .map(block -> block.hash().toLowerCase(java.util.Locale.ROOT))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    int changed = 0;
    for (Withdrawal withdrawal :
        withdrawals.findByReceiptBlockHashes(reorg.chainId(), orphanedHashes)) {
      if (withdrawal.status() == WithdrawalStatus.SETTLED
          || withdrawal.status() == WithdrawalStatus.CONFIRMING) {
        requireReconciliation(
            withdrawal.id(),
            ReconciliationReason.WITHDRAWAL_REORG,
            "orphaned-receipt-block:" + withdrawal.receiptBlockHash(),
            withdrawal.status() == WithdrawalStatus.SETTLED);
        if (withdrawal.transactionHash() != null) {
          runtime.markReorged(
              withdrawal.transactionHash(),
              "orphaned-receipt-block:" + withdrawal.receiptBlockHash());
        }
        changed++;
      }
    }
    return changed;
  }

  private void progress(Withdrawal withdrawal) {
    if (withdrawal.status() == WithdrawalStatus.SUBMISSION_PENDING
        || withdrawal.status() == WithdrawalStatus.BROADCAST_UNKNOWN) {
      executeOrResume(withdrawal);
    }
    Withdrawal current = withdrawals.find(withdrawal.id()).orElseThrow();
    if (current.status() == WithdrawalStatus.CONFIRMING) {
      trackReceipt(current);
    } else if (current.status() == WithdrawalStatus.BROADCAST_UNKNOWN
        && timedOut(current)) {
      requireReconciliation(
          current.id(),
          ReconciliationReason.WITHDRAWAL_CHAIN_UNCERTAIN,
          "broadcast-remained-unknown-after-timeout",
          false);
    }
  }

  private void executeOrResume(Withdrawal initial) {
    Asset asset = assets.findById(initial.assetId()).orElseThrow();
    policy.validate(asset, initial.amount(), initial.destination());
    TransactionOperation operation =
        initial.operationId() == null
            ? operation(initial, asset)
            : runtimeStore.findOperation(initial.operationId()).orElseGet(() -> operation(initial, asset));
    runtimeStore.createOrGetOperation(operation);
    Withdrawal pending = markSubmissionPending(initial.id(), operation.id());
    try {
      applyExecutionResult(pending.id(), resumeExecution(operation));
    } catch (ChainGatewayException exception) {
      if (exception.broadcastUnknown()) {
        Optional<TransactionAttempt> attempt = runtimeStore.findLatestAttempt(operation.id());
        if (attempt.isPresent() && attempt.orElseThrow().transactionHash() != null) {
          markBroadcastUnknown(pending.id(), attempt.orElseThrow(), exception.code());
        } else {
          requireReconciliation(
              pending.id(),
              ReconciliationReason.WITHDRAWAL_CHAIN_UNCERTAIN,
              "broadcast-unknown-without-local-hash:" + exception.code(),
              false);
        }
      } else {
        release(pending.id(), exception.code());
      }
    }
  }

  private TransactionExecutionResult resumeExecution(TransactionOperation operation) {
    if (operation.type() != TransactionOperationType.SAFE_ERC20_TRANSFER) {
      return runtime.execute(operation, feePolicy);
    }
    TransactionAttempt approvedAttempt =
        runtimeStore
            .findLatestAttempt(operation.id())
            .orElseThrow(() -> new IllegalStateException("Safe operation has no approved attempt"));
    return runtime.executePrepared(operation.id(), approvedAttempt.unsignedPayloadHash());
  }

  private TransactionOperation operation(Withdrawal withdrawal, Asset asset) {
    return operation(withdrawal, asset, TransactionOperationType.ERC20_TRANSFER);
  }

  private TransactionOperation safeOperation(Withdrawal withdrawal, Asset asset) {
    return operation(withdrawal, asset, TransactionOperationType.SAFE_ERC20_TRANSFER);
  }

  private TransactionOperation operation(
      Withdrawal withdrawal, Asset asset, TransactionOperationType operationType) {
    var contractCall =
        transferFactory.create(asset.tokenAddress(), withdrawal.destination(), withdrawal.amount());
    String operationKey =
        operationType == TransactionOperationType.SAFE_ERC20_TRANSFER
            ? "safe-withdrawal-operation:"
            : "withdrawal-operation:";
    UUID operationId =
        withdrawal.operationId() == null
            ? UUID.nameUUIDFromBytes(
                (operationKey + withdrawal.id()).getBytes(StandardCharsets.UTF_8))
            : withdrawal.operationId();
    return TransactionOperation.createWithId(
        operationId,
        AGGREGATE_TYPE,
        withdrawal.id(),
        withdrawal.merchantId(),
        operationType,
        new TransactionCall(
            withdrawal.chainId(),
            signerAddress,
            contractCall.target(),
            BigInteger.ZERO,
            contractCall.data()),
        withdrawal.createdAt());
  }

  private void rejectSafeActionApprovalBypass(Withdrawal withdrawal) {
    if (runtimeStore
        .findOperation(
            AGGREGATE_TYPE, withdrawal.id(), TransactionOperationType.SAFE_ERC20_TRANSFER)
        .isPresent()) {
      throw new SafeActionApprovalRequiredException();
    }
  }

  private Withdrawal markSubmissionPending(UUID withdrawalId, UUID operationId) {
    return transactions.required(
        () -> {
          Withdrawal current = withdrawals.findForUpdate(withdrawalId).orElseThrow();
          if (current.status() == WithdrawalStatus.BROADCAST_UNKNOWN) {
            return current;
          }
          if (current.status() == WithdrawalStatus.SUBMISSION_PENDING
              && operationId.equals(current.operationId())) {
            return current;
          }
          Withdrawal pending = current.submissionPending(operationId, clock.instant());
          withdrawals.save(pending);
          events.recordWithdrawal(
              pending, OutboxEventType.WITHDRAWAL_SUBMISSION_PENDING_V1, clock.instant());
          return pending;
        });
  }

  private void applyExecutionResult(UUID withdrawalId, TransactionExecutionResult result) {
    if (result.outcome() == TransactionExecutionResult.Outcome.BROADCAST_UNKNOWN) {
      markBroadcastUnknown(
          withdrawalId,
          result.attempt(),
          result.attempt().failureCode() == null
              ? "BROADCAST_UNKNOWN"
              : result.attempt().failureCode());
      return;
    }
    transactions.required(
        () -> {
          Withdrawal current = withdrawals.findForUpdate(withdrawalId).orElseThrow();
          if (current.status() == WithdrawalStatus.CONFIRMING
              && result.attempt().transactionHash().equals(current.transactionHash())) {
            return;
          }
          Withdrawal confirming =
              current.confirming(
                  result.operation().id(),
                  result.attempt().transactionHash(),
                  null,
                  null,
                  clock.instant());
          withdrawals.save(confirming);
          events.recordWithdrawal(
              confirming, OutboxEventType.WITHDRAWAL_CONFIRMING_V1, clock.instant());
        });
  }

  private void markBroadcastUnknown(
      UUID withdrawalId, TransactionAttempt attempt, String failureCode) {
    transactions.required(
        () -> {
          Withdrawal current = withdrawals.findForUpdate(withdrawalId).orElseThrow();
          if (current.status() == WithdrawalStatus.BROADCAST_UNKNOWN
              && attempt.transactionHash().equals(current.transactionHash())
              && Objects.equals(failureCode, current.failureCode())) {
            return;
          }
          Withdrawal unknown =
              current.broadcastUnknown(
                  attempt.operationId(), attempt.transactionHash(), failureCode, clock.instant());
          withdrawals.save(unknown);
          events.recordWithdrawal(
              unknown, OutboxEventType.WITHDRAWAL_BROADCAST_UNKNOWN_V1, clock.instant());
        });
  }

  private void trackReceipt(Withdrawal withdrawal) {
    Optional<ChainReceipt> receipt;
    try {
      receipt = gateway.findReceipt(withdrawal.transactionHash());
    } catch (ChainGatewayException unavailable) {
      if (timedOut(withdrawal)) {
        requireReconciliation(
            withdrawal.id(),
            ReconciliationReason.WITHDRAWAL_CHAIN_UNCERTAIN,
            "receipt-rpc-unavailable:" + unavailable.code(),
            false);
      }
      return;
    }
    if (receipt.isEmpty()) {
      handleMissingReceipt(withdrawal);
      return;
    }
    ChainReceipt evidence = receipt.orElseThrow();
    if (!evidence.successful()) {
      runtime.markDropped(withdrawal.transactionHash(), "WITHDRAWAL_RECEIPT_REVERTED");
      release(withdrawal.id(), "WITHDRAWAL_RECEIPT_REVERTED");
      return;
    }
    runtime.markConfirmed(withdrawal.transactionHash());
    Withdrawal withReceipt = recordReceipt(withdrawal.id(), evidence);
    BigInteger latest = gateway.latestBlockNumber(withReceipt.chainId());
    if (latest.compareTo(evidence.blockNumber()) < 0) {
      requireReconciliation(
          withReceipt.id(),
          ReconciliationReason.WITHDRAWAL_CHAIN_UNCERTAIN,
          "latest-block-behind-receipt",
          false);
      return;
    }
    BigInteger confirmations = latest.subtract(evidence.blockNumber()).add(BigInteger.ONE);
    if (confirmations.compareTo(BigInteger.valueOf(finalityConfirmations)) >= 0) {
      settle(withReceipt.id(), evidence);
    }
  }

  private void handleMissingReceipt(Withdrawal withdrawal) {
    if (!timedOut(withdrawal)) {
      return;
    }
    try {
      if (gateway.transactionKnown(withdrawal.transactionHash())) {
        return;
      }
    } catch (ChainGatewayException unavailable) {
      requireReconciliation(
          withdrawal.id(),
          ReconciliationReason.WITHDRAWAL_CHAIN_UNCERTAIN,
          "drop-check-unavailable:" + unavailable.code(),
          false);
      return;
    }
    runtime.markDropped(withdrawal.transactionHash(), "WITHDRAWAL_DROPPED");
    release(withdrawal.id(), "WITHDRAWAL_DROPPED");
  }

  private Withdrawal recordReceipt(UUID withdrawalId, ChainReceipt receipt) {
    return transactions.required(
        () -> {
          Withdrawal current = withdrawals.findForUpdate(withdrawalId).orElseThrow();
          if (receipt.blockHash().equals(current.receiptBlockHash())) {
            return current;
          }
          Withdrawal confirming =
              current.confirming(
                  current.operationId(),
                  receipt.transactionHash(),
                  receipt.blockNumber(),
                  receipt.blockHash(),
                  clock.instant());
          withdrawals.save(confirming);
          events.recordWithdrawal(
              confirming, OutboxEventType.WITHDRAWAL_CONFIRMING_V1, clock.instant());
          return confirming;
        });
  }

  private void settle(UUID withdrawalId, ChainReceipt receipt) {
    Withdrawal settled =
        transactions.required(
            () -> {
              Withdrawal snapshot = withdrawals.findForUpdate(withdrawalId).orElseThrow();
              if (snapshot.status() == WithdrawalStatus.SETTLED) {
                return snapshot;
              }
              return withdrawals.withBalanceLock(
                  snapshot.merchantId(),
                  snapshot.assetId(),
                  () -> {
                    LedgerJournal settlement =
                        LedgerJournal.withdrawalSettlement(snapshot, clock.instant());
                    funds.appendJournal(settlement);
                    Withdrawal updated =
                        snapshot.settled(
                            settlement.id(),
                            receipt.blockNumber(),
                            receipt.blockHash(),
                            clock.instant());
                    withdrawals.save(updated);
                    events.recordJournal(
                        updated,
                        settlement,
                        OutboxEventType.LEDGER_JOURNAL_POSTED_V1,
                        clock.instant());
                    events.recordWithdrawal(
                        updated, OutboxEventType.WITHDRAWAL_SETTLED_V1, clock.instant());
                    return updated;
                  });
            });
    runtime.markFinalized(receipt.transactionHash());
    settledObserver.settled(settled, Duration.between(settled.createdAt(), clock.instant()));
  }

  private void release(UUID withdrawalId, String failureCode) {
    transactions.required(
        () -> {
          Withdrawal snapshot = withdrawals.findForUpdate(withdrawalId).orElseThrow();
          if (snapshot.status() == WithdrawalStatus.FAILED_RELEASED) {
            return;
          }
          withdrawals.withBalanceLock(
              snapshot.merchantId(),
              snapshot.assetId(),
              () -> {
                LedgerJournal freeze =
                    funds.findJournal(snapshot.freezeJournalId()).orElseThrow();
                LedgerJournal release =
                    LedgerJournal.withdrawalRelease(snapshot, freeze, clock.instant());
                funds.appendJournal(release);
                Withdrawal updated =
                    snapshot.failedReleased(release.id(), failureCode, clock.instant());
                withdrawals.save(updated);
                events.recordJournal(
                    updated,
                    release,
                    OutboxEventType.LEDGER_JOURNAL_POSTED_V1,
                    clock.instant());
                events.recordWithdrawal(
                    updated,
                    OutboxEventType.WITHDRAWAL_FAILED_RELEASED_V1,
                    clock.instant());
                return null;
              });
        });
  }

  private void requireReconciliation(
      UUID withdrawalId,
      ReconciliationReason reason,
      String evidence,
      boolean restoreSettlement) {
    transactions.required(
        () -> {
          Withdrawal current = withdrawals.findForUpdate(withdrawalId).orElseThrow();
          if (current.status() == WithdrawalStatus.RECONCILIATION_REQUIRED) {
            return;
          }
          UUID restoreJournalId = null;
          if (restoreSettlement) {
            LedgerJournal settlement =
                funds.findJournal(current.settlementJournalId()).orElseThrow();
            LedgerJournal restore =
                LedgerJournal.withdrawalReorgRestore(current, settlement, clock.instant());
            funds.appendJournal(restore);
            restoreJournalId = restore.id();
            events.recordJournal(
                current,
                restore,
                OutboxEventType.LEDGER_JOURNAL_POSTED_V1,
                clock.instant());
          }
          ReconciliationCase reconciliationCase =
              reconciliationCases
                  .findOpenByWithdrawalId(current.id())
                  .orElseGet(
                      () ->
                          ReconciliationCase.openWithdrawal(
                              UUID.randomUUID(),
                              current.id(),
                              current.merchantId(),
                              reason,
                              evidence,
                              SYSTEM_ACTOR,
                              clock.instant()));
          reconciliationCases.save(reconciliationCase);
          Withdrawal updated =
              current.reconciliationRequired(
                  reconciliationCase.id(), restoreJournalId, evidence, clock.instant());
          withdrawals.save(updated);
          events.recordWithdrawal(
              updated,
              OutboxEventType.WITHDRAWAL_RECONCILIATION_REQUIRED_V1,
              clock.instant());
        });
  }

  private boolean timedOut(Withdrawal withdrawal) {
    Instant trackingStarted =
        withdrawal.timeline().stream()
            .filter(
                event ->
                    event.status() == WithdrawalStatus.BROADCAST_UNKNOWN
                        || event.status() == WithdrawalStatus.CONFIRMING)
            .map(WithdrawalTimelineEntry::occurredAt)
            .min(Instant::compareTo)
            .orElse(withdrawal.updatedAt());
    return !clock.instant().isBefore(trackingStarted.plus(receiptTimeout));
  }

  private static WithdrawalCreationResult replayResult(
      Withdrawal existing, RequestHash requestHash) {
    if (existing.requestHash().equals(requestHash)) {
      return new WithdrawalCreationResult(existing, false);
    }
    throw new IdempotencyKeyReusedException();
  }

  private static String canonicalRequest(CreateWithdrawalCommand command) {
    return """
        {"merchantId":"%s","chainId":"%d","tokenAddress":"%s","destination":"%s","amountAtomic":"%s"}
        """
        .formatted(
            command.merchantId().value(),
            command.chainId().value(),
            command.tokenAddress().canonical(),
            command.destination().canonical(),
            command.amount().value())
        .strip();
  }
}
