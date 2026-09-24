package io.sentinelpay.funds;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable withdrawal snapshot with explicit ledger, transaction, receipt, and case links. */
public record Withdrawal(
    UUID id,
    MerchantId merchantId,
    IdempotencyKey idempotencyKey,
    RequestHash requestHash,
    UUID assetId,
    ChainId chainId,
    EvmAddress destination,
    AtomicAmount amount,
    WithdrawalStatus status,
    UUID freezeJournalId,
    UUID releaseJournalId,
    UUID settlementJournalId,
    UUID reorgJournalId,
    UUID operationId,
    TransactionHash transactionHash,
    BigInteger receiptBlockNumber,
    String receiptBlockHash,
    UUID reconciliationCaseId,
    String failureCode,
    Instant createdAt,
    Instant updatedAt,
    List<WithdrawalTimelineEntry> timeline) {
  public Withdrawal {
    Objects.requireNonNull(id, "Withdrawal ID must not be null");
    Objects.requireNonNull(merchantId, "Merchant ID must not be null");
    Objects.requireNonNull(idempotencyKey, "Idempotency key must not be null");
    Objects.requireNonNull(requestHash, "Request hash must not be null");
    Objects.requireNonNull(assetId, "Asset ID must not be null");
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(destination, "Destination must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
    Objects.requireNonNull(status, "Withdrawal status must not be null");
    Objects.requireNonNull(createdAt, "Creation time must not be null");
    Objects.requireNonNull(updatedAt, "Update time must not be null");
    Objects.requireNonNull(timeline, "Withdrawal timeline must not be null");
    timeline = List.copyOf(timeline);
    if (!amount.isPositive() || updatedAt.isBefore(createdAt) || timeline.isEmpty()) {
      throw new IllegalArgumentException("Withdrawal amount, timestamps, or timeline are invalid");
    }
    validateLinks(
        status,
        freezeJournalId,
        releaseJournalId,
        settlementJournalId,
        reorgJournalId,
        operationId,
        transactionHash,
        receiptBlockNumber,
        receiptBlockHash,
        reconciliationCaseId);
  }

  public static Withdrawal requested(
      UUID id,
      MerchantId merchantId,
      IdempotencyKey idempotencyKey,
      RequestHash requestHash,
      Asset asset,
      EvmAddress destination,
      AtomicAmount amount,
      Instant now) {
    return new Withdrawal(
        id,
        merchantId,
        idempotencyKey,
        requestHash,
        asset.id(),
        asset.chainId(),
        destination,
        amount,
        WithdrawalStatus.REQUESTED,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        now,
        now,
        List.of(event(WithdrawalStatus.REQUESTED, now, "request:" + requestHash.value())));
  }

  public Withdrawal frozen(UUID journalId, Instant now) {
    requireTransition(WithdrawalStatus.FUNDS_FROZEN, WithdrawalStatus.REQUESTED);
    return copy(
        WithdrawalStatus.FUNDS_FROZEN,
        journalId,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        now,
        "freeze-journal:" + journalId);
  }

  public Withdrawal submissionPending(UUID transactionOperationId, Instant now) {
    requireTransition(
        WithdrawalStatus.SUBMISSION_PENDING,
        WithdrawalStatus.FUNDS_FROZEN,
        WithdrawalStatus.SUBMISSION_PENDING,
        WithdrawalStatus.BROADCAST_UNKNOWN);
    return copy(
        WithdrawalStatus.SUBMISSION_PENDING,
        freezeJournalId,
        releaseJournalId,
        settlementJournalId,
        reorgJournalId,
        transactionOperationId,
        transactionHash,
        receiptBlockNumber,
        receiptBlockHash,
        reconciliationCaseId,
        failureCode,
        now,
        "operation:" + transactionOperationId);
  }

  public Withdrawal broadcastUnknown(
      UUID transactionOperationId, TransactionHash hash, String failure, Instant now) {
    requireTransition(
        WithdrawalStatus.BROADCAST_UNKNOWN,
        WithdrawalStatus.SUBMISSION_PENDING,
        WithdrawalStatus.BROADCAST_UNKNOWN,
        WithdrawalStatus.CONFIRMING);
    return copy(
        WithdrawalStatus.BROADCAST_UNKNOWN,
        freezeJournalId,
        null,
        null,
        null,
        transactionOperationId,
        Objects.requireNonNull(hash, "Unknown broadcast must retain the local transaction hash"),
        null,
        null,
        null,
        Objects.requireNonNull(failure, "Unknown broadcast failure must not be null"),
        now,
        "broadcast-unknown:" + failure + ":" + hash.value());
  }

  public Withdrawal confirming(
      UUID transactionOperationId,
      TransactionHash hash,
      BigInteger blockNumber,
      String blockHash,
      Instant now) {
    requireTransition(
        WithdrawalStatus.CONFIRMING,
        WithdrawalStatus.SUBMISSION_PENDING,
        WithdrawalStatus.BROADCAST_UNKNOWN,
        WithdrawalStatus.CONFIRMING);
    String evidence =
        blockHash == null
            ? "transaction:" + hash.value()
            : "receipt:" + hash.value() + "@" + blockHash;
    return copy(
        WithdrawalStatus.CONFIRMING,
        freezeJournalId,
        null,
        null,
        null,
        transactionOperationId,
        Objects.requireNonNull(hash, "Confirming withdrawal must retain a transaction hash"),
        blockNumber,
        blockHash,
        null,
        null,
        now,
        evidence);
  }

  public Withdrawal settled(
      UUID journalId, BigInteger blockNumber, String blockHash, Instant now) {
    requireTransition(WithdrawalStatus.SETTLED, WithdrawalStatus.CONFIRMING);
    Objects.requireNonNull(blockNumber, "Settlement receipt block number must not be null");
    Objects.requireNonNull(blockHash, "Settlement receipt block hash must not be null");
    return copy(
        WithdrawalStatus.SETTLED,
        freezeJournalId,
        null,
        journalId,
        null,
        operationId,
        transactionHash,
        blockNumber,
        blockHash,
        null,
        null,
        now,
        "settlement-journal:" + journalId + ":receipt-block:" + blockHash);
  }

  public Withdrawal failedReleased(UUID journalId, String failure, Instant now) {
    requireTransition(
        WithdrawalStatus.FAILED_RELEASED,
        WithdrawalStatus.FUNDS_FROZEN,
        WithdrawalStatus.SUBMISSION_PENDING,
        WithdrawalStatus.BROADCAST_UNKNOWN,
        WithdrawalStatus.CONFIRMING);
    return copy(
        WithdrawalStatus.FAILED_RELEASED,
        freezeJournalId,
        journalId,
        null,
        null,
        operationId,
        transactionHash,
        receiptBlockNumber,
        receiptBlockHash,
        null,
        Objects.requireNonNull(failure, "Release failure code must not be null"),
        now,
        "release-journal:" + journalId + ":failure:" + failure);
  }

  public Withdrawal reconciliationRequired(
      UUID caseId, UUID restoreJournalId, String evidence, Instant now) {
    requireTransition(
        WithdrawalStatus.RECONCILIATION_REQUIRED,
        WithdrawalStatus.SUBMISSION_PENDING,
        WithdrawalStatus.BROADCAST_UNKNOWN,
        WithdrawalStatus.CONFIRMING,
        WithdrawalStatus.SETTLED);
    return copy(
        WithdrawalStatus.RECONCILIATION_REQUIRED,
        freezeJournalId,
        null,
        settlementJournalId,
        restoreJournalId,
        operationId,
        transactionHash,
        receiptBlockNumber,
        receiptBlockHash,
        Objects.requireNonNull(caseId, "Reconciliation case ID must not be null"),
        evidence,
        now,
        "reconciliation-case:" + caseId + ":" + evidence);
  }

  private Withdrawal copy(
      WithdrawalStatus target,
      UUID freeze,
      UUID release,
      UUID settlement,
      UUID reorg,
      UUID operation,
      TransactionHash transaction,
      BigInteger blockNumber,
      String blockHash,
      UUID reconciliation,
      String failure,
      Instant now,
      String evidence) {
    if (now.isBefore(updatedAt)) {
      throw new IllegalArgumentException("Withdrawal transitions must not move backwards in time");
    }
    List<WithdrawalTimelineEntry> updatedTimeline = new ArrayList<>(timeline);
    if (target != status || !timeline.getLast().evidence().equals(evidence)) {
      updatedTimeline.add(event(target, now, evidence));
    }
    return new Withdrawal(
        id,
        merchantId,
        idempotencyKey,
        requestHash,
        assetId,
        chainId,
        destination,
        amount,
        target,
        freeze,
        release,
        settlement,
        reorg,
        operation,
        transaction,
        blockNumber,
        blockHash,
        reconciliation,
        failure,
        createdAt,
        now,
        updatedTimeline);
  }

  private void requireTransition(WithdrawalStatus target, WithdrawalStatus... allowed) {
    for (WithdrawalStatus candidate : allowed) {
      if (status == candidate) {
        return;
      }
    }
    throw new InvalidWithdrawalStateException(status, target);
  }

  private static void validateLinks(
      WithdrawalStatus status,
      UUID freezeJournalId,
      UUID releaseJournalId,
      UUID settlementJournalId,
      UUID reorgJournalId,
      UUID operationId,
      TransactionHash transactionHash,
      BigInteger receiptBlockNumber,
      String receiptBlockHash,
      UUID reconciliationCaseId) {
    if (status != WithdrawalStatus.REQUESTED && freezeJournalId == null) {
      throw new IllegalArgumentException("A progressed withdrawal must reference its freeze journal");
    }
    if ((status == WithdrawalStatus.FAILED_RELEASED) != (releaseJournalId != null)) {
      throw new IllegalArgumentException("Only a released withdrawal references a release journal");
    }
    if ((status == WithdrawalStatus.SETTLED || status == WithdrawalStatus.RECONCILIATION_REQUIRED)
        && reorgJournalId != null
        && settlementJournalId == null) {
      throw new IllegalArgumentException("A reorg restore requires an original settlement journal");
    }
    if (status == WithdrawalStatus.SETTLED && settlementJournalId == null) {
      throw new IllegalArgumentException("A settled withdrawal must reference its settlement journal");
    }
    if ((status == WithdrawalStatus.RECONCILIATION_REQUIRED)
        != (reconciliationCaseId != null)) {
      throw new IllegalArgumentException(
          "Only a reconciliation withdrawal references a reconciliation case");
    }
    if ((status == WithdrawalStatus.SUBMISSION_PENDING
            || status == WithdrawalStatus.BROADCAST_UNKNOWN
            || status == WithdrawalStatus.CONFIRMING
            || status == WithdrawalStatus.SETTLED
            || status == WithdrawalStatus.RECONCILIATION_REQUIRED)
        && operationId == null) {
      throw new IllegalArgumentException("Submitted withdrawal must reference an operation");
    }
    if ((status == WithdrawalStatus.BROADCAST_UNKNOWN
            || status == WithdrawalStatus.CONFIRMING
            || status == WithdrawalStatus.SETTLED)
        && transactionHash == null) {
      throw new IllegalArgumentException("Broadcast withdrawal must retain its transaction hash");
    }
    if ((receiptBlockNumber == null) != (receiptBlockHash == null)) {
      throw new IllegalArgumentException("Receipt block number and hash must be present together");
    }
  }

  private static WithdrawalTimelineEntry event(
      WithdrawalStatus status, Instant at, String evidence) {
    return new WithdrawalTimelineEntry(UUID.randomUUID(), status, at, evidence);
  }
}
