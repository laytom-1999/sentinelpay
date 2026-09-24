package io.sentinelpay.agent.action;

import io.sentinelpay.chain.gateway.ChainSimulationEvidence;
import io.sentinelpay.chain.gateway.PreparedTransaction;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.model.RequestHash;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable audit snapshot for one approval-gated ERC20 transfer. */
public record SafeErc20Action(
    UUID id,
    IdempotencyKey idempotencyKey,
    RequestHash requestHash,
    SafeErc20TransferDraft draft,
    SafeActionStatus status,
    String policyVersion,
    UUID withdrawalId,
    UUID operationId,
    PreparedTransaction preparedTransaction,
    ChainSimulationEvidence simulation,
    String approvalPayloadHash,
    Instant expiresAt,
    String approvedBy,
    Instant approvedAt,
    String executedBy,
    UUID executionToken,
    Instant executionLeaseUntil,
    String executionOutcome,
    String transactionHash,
    String failureCode,
    Instant createdAt,
    Instant updatedAt,
    long version) {
  public SafeErc20Action {
    Objects.requireNonNull(id, "Action ID must not be null");
    Objects.requireNonNull(idempotencyKey, "Idempotency key must not be null");
    Objects.requireNonNull(requestHash, "Request hash must not be null");
    Objects.requireNonNull(draft, "Draft must not be null");
    Objects.requireNonNull(status, "Status must not be null");
    Objects.requireNonNull(policyVersion, "Policy version must not be null");
    Objects.requireNonNull(createdAt, "Creation time must not be null");
    Objects.requireNonNull(updatedAt, "Update time must not be null");
    if (version < 0 || updatedAt.isBefore(createdAt)) {
      throw new IllegalArgumentException("Safe action version or timestamps are invalid");
    }
    if (status != SafeActionStatus.BUILDING
        && status != SafeActionStatus.FAILED
        && (withdrawalId == null
            || operationId == null
            || preparedTransaction == null
            || simulation == null
            || approvalPayloadHash == null
            || expiresAt == null)) {
      throw new IllegalArgumentException("Prepared safe action evidence is incomplete");
    }
    if ((status == SafeActionStatus.APPROVED
            || status == SafeActionStatus.EXECUTING
            || status == SafeActionStatus.EXECUTED)
        && (approvedBy == null || approvedAt == null)) {
      throw new IllegalArgumentException("Approved safe action must retain approver evidence");
    }
    if (status == SafeActionStatus.EXECUTING
        && (executedBy == null || executionToken == null || executionLeaseUntil == null)) {
      throw new IllegalArgumentException("Executing safe action must retain its lease evidence");
    }
  }

  public static SafeErc20Action building(
      UUID id,
      IdempotencyKey idempotencyKey,
      RequestHash requestHash,
      SafeErc20TransferDraft draft,
      String policyVersion,
      Instant now) {
    return new SafeErc20Action(
        id, idempotencyKey, requestHash, draft, SafeActionStatus.BUILDING, policyVersion,
        null, null, null, null, null, null, null, null, null, null, null,
        null, null, null, now, now, 0);
  }

  public SafeErc20Action ready(
      UUID withdrawal,
      UUID operation,
      PreparedTransaction prepared,
      ChainSimulationEvidence simulationEvidence,
      Instant expiry,
      Instant now) {
    if (status != SafeActionStatus.BUILDING) {
      throw new InvalidSafeActionStateException(
          "Only a building safe action can become approval-ready");
    }
    String approvalHash =
        SafeActionApprovalHash.compute(id, operation, draft, prepared, expiry, policyVersion);
    return copy(
        SafeActionStatus.PENDING_APPROVAL,
        withdrawal,
        operation,
        prepared,
        simulationEvidence,
        approvalHash,
        expiry,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        now);
  }

  public SafeErc20Action approve(String approver, Instant now) {
    if (status != SafeActionStatus.PENDING_APPROVAL || !now.isBefore(expiresAt)) {
      throw new InvalidSafeActionStateException("Safe action is not eligible for approval");
    }
    return copy(
        SafeActionStatus.APPROVED, withdrawalId, operationId, preparedTransaction, simulation,
        approvalPayloadHash, expiresAt, Objects.requireNonNull(approver), now, null, null, null,
        null, null, null, now);
  }

  public SafeErc20Action beginExecution(
      String executor, UUID token, Instant leaseUntil, Instant now) {
    if (status != SafeActionStatus.APPROVED
        && !(status == SafeActionStatus.EXECUTING
            && executionLeaseUntil != null
            && !now.isBefore(executionLeaseUntil))) {
      throw new InvalidSafeActionStateException("Safe action approval was already consumed");
    }
    return copy(
        SafeActionStatus.EXECUTING, withdrawalId, operationId, preparedTransaction, simulation,
        approvalPayloadHash, expiresAt, approvedBy, approvedAt, Objects.requireNonNull(executor),
        Objects.requireNonNull(token), Objects.requireNonNull(leaseUntil), null, null, null, now);
  }

  public SafeErc20Action executed(String outcome, String hash, Instant now) {
    if (status != SafeActionStatus.EXECUTING) {
      throw new InvalidSafeActionStateException("Safe action is not executing");
    }
    return copy(
        SafeActionStatus.EXECUTED, withdrawalId, operationId, preparedTransaction, simulation,
        approvalPayloadHash, expiresAt, approvedBy, approvedAt, executedBy, executionToken,
        executionLeaseUntil, Objects.requireNonNull(outcome), hash, null, now);
  }

  public SafeErc20Action failed(String code, Instant now) {
    return copy(
        SafeActionStatus.FAILED, withdrawalId, operationId, preparedTransaction, simulation,
        approvalPayloadHash, expiresAt, approvedBy, approvedAt, executedBy, executionToken,
        executionLeaseUntil, executionOutcome, transactionHash, Objects.requireNonNull(code), now);
  }

  public SafeErc20Action expired(Instant now) {
    if (status != SafeActionStatus.PENDING_APPROVAL && status != SafeActionStatus.APPROVED) {
      throw new InvalidSafeActionStateException(
          "Safe action cannot expire from its current status");
    }
    return copy(
        SafeActionStatus.EXPIRED, withdrawalId, operationId, preparedTransaction, simulation,
        approvalPayloadHash, expiresAt, approvedBy, approvedAt, executedBy, executionToken,
        executionLeaseUntil, executionOutcome, transactionHash, "APPROVAL_EXPIRED", now);
  }

  private SafeErc20Action copy(
      SafeActionStatus nextStatus,
      UUID withdrawal,
      UUID operation,
      PreparedTransaction prepared,
      ChainSimulationEvidence simulationEvidence,
      String approvalHash,
      Instant expiry,
      String approver,
      Instant approvalTime,
      String executor,
      UUID token,
      Instant leaseUntil,
      String outcome,
      String hash,
      String failure,
      Instant now) {
    return new SafeErc20Action(
        id, idempotencyKey, requestHash, draft, nextStatus, policyVersion, withdrawal, operation,
        prepared, simulationEvidence, approvalHash, expiry, approver, approvalTime, executor, token,
        leaseUntil, outcome, hash, failure, createdAt, now, version + 1);
  }
}
