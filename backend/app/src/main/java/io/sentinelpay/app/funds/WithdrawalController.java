package io.sentinelpay.app.funds;

import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.funds.Asset;
import io.sentinelpay.funds.AssetRegistry;
import io.sentinelpay.funds.CreateWithdrawalCommand;
import io.sentinelpay.funds.Withdrawal;
import io.sentinelpay.funds.WithdrawalService;
import io.sentinelpay.reconciliation.ReconciliationCase;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tenant-scoped withdrawal command and evidence API; raw signed bytes never leave the backend. */
@RestController
@RequestMapping("/api/v1/withdrawals")
class WithdrawalController {
  private final WithdrawalService withdrawals;
  private final AssetRegistry assets;
  private final TransactionRuntimeStore runtime;
  private final ReconciliationCaseStore reconciliationCases;
  private final OperationalObservation observations;

  WithdrawalController(
      WithdrawalService withdrawals,
      AssetRegistry assets,
      TransactionRuntimeStore runtime,
      ReconciliationCaseStore reconciliationCases,
      OperationalObservation observations) {
    this.withdrawals = withdrawals;
    this.assets = assets;
    this.runtime = runtime;
    this.reconciliationCases = reconciliationCases;
    this.observations = observations;
  }

  @PostMapping
  ResponseEntity<WithdrawalResponse> create(
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @Valid @RequestBody CreateWithdrawalRequest request,
      HttpServletRequest servletRequest) {
    return observations.observe(
        "sentinelpay.withdrawal.lifecycle",
        "create",
        () -> {
          ActorPrincipal actor = requireActor(servletRequest);
          MerchantId merchant = soleMerchantScope(actor);
          var result =
              withdrawals.create(
                  actor,
                  new CreateWithdrawalCommand(
                      merchant,
                      new IdempotencyKey(idempotencyKey),
                      new ChainId(request.chainId()),
                      EvmAddress.parse(request.tokenAddress()),
                      EvmAddress.parse(request.destination()),
                      new AtomicAmount(request.amountAtomic())));
          return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
              .body(response(result.withdrawal()));
        });
  }

  @GetMapping
  List<WithdrawalResponse> list(HttpServletRequest request) {
    ActorPrincipal actor = requireActor(request);
    MerchantId merchant = soleMerchantScope(actor);
    return withdrawals.list(actor, merchant).stream().map(this::response).toList();
  }

  @GetMapping("/{withdrawalId}")
  WithdrawalResponse get(@PathVariable UUID withdrawalId, HttpServletRequest request) {
    return response(requireWithdrawal(withdrawalId, request));
  }

  @PostMapping("/{withdrawalId}/submit")
  WithdrawalResponse submit(@PathVariable UUID withdrawalId, HttpServletRequest request) {
    return observations.observe(
        "sentinelpay.withdrawal.lifecycle",
        "submit",
        () -> {
          ActorPrincipal actor = requireActor(request);
          MerchantId merchant = soleMerchantScope(actor);
          return withdrawals
              .submit(actor, merchant, withdrawalId)
              .map(this::response)
              .orElseThrow(WithdrawalController::notFound);
        });
  }

  @PostMapping("/{withdrawalId}/replace")
  WithdrawalResponse replace(@PathVariable UUID withdrawalId, HttpServletRequest request) {
    return observations.observe(
        "sentinelpay.withdrawal.lifecycle",
        "replace",
        () -> {
          ActorPrincipal actor = requireActor(request);
          MerchantId merchant = soleMerchantScope(actor);
          return withdrawals
              .replace(actor, merchant, withdrawalId)
              .map(this::response)
              .orElseThrow(WithdrawalController::notFound);
        });
  }

  @GetMapping("/{withdrawalId}/operations")
  List<OperationResponse> operations(
      @PathVariable UUID withdrawalId, HttpServletRequest request) {
    Withdrawal withdrawal = requireWithdrawal(withdrawalId, request);
    return runtime.findOperations("WITHDRAWAL", withdrawal.id()).stream()
        .map(
            operation ->
                OperationResponse.from(operation, runtime.findAttempts(operation.id())))
        .toList();
  }

  @GetMapping("/{withdrawalId}/reconciliation-case")
  ReconciliationResponse reconciliationCase(
      @PathVariable UUID withdrawalId, HttpServletRequest request) {
    Withdrawal withdrawal = requireWithdrawal(withdrawalId, request);
    return reconciliationCases
        .findOpenByWithdrawalId(withdrawal.id())
        .map(ReconciliationResponse::from)
        .orElseThrow(WithdrawalController::notFound);
  }

  private Withdrawal requireWithdrawal(UUID withdrawalId, HttpServletRequest request) {
    ActorPrincipal actor = requireActor(request);
    MerchantId merchant = soleMerchantScope(actor);
    return withdrawals
        .find(actor, merchant, withdrawalId)
        .orElseThrow(WithdrawalController::notFound);
  }

  private WithdrawalResponse response(Withdrawal withdrawal) {
    Asset asset = assets.findById(withdrawal.assetId()).orElseThrow(WithdrawalController::notFound);
    return WithdrawalResponse.from(withdrawal, asset);
  }

  private static ActorPrincipal requireActor(HttpServletRequest request) {
    return RequestActorPrincipal.find(request)
        .orElseThrow(
            () ->
                new ApiException(
                    "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "Authentication is required."));
  }

  private static MerchantId soleMerchantScope(ActorPrincipal actor) {
    List<String> scopes =
        actor.merchantScopes().stream().filter(scope -> !scope.equals("*")).toList();
    if (scopes.size() != 1) {
      throw new ApiException(
          "INVALID_REQUEST",
          HttpStatus.BAD_REQUEST,
          "A single merchant scope is required for this withdrawal request.");
    }
    return new MerchantId(scopes.getFirst());
  }

  private static ApiException notFound() {
    return new ApiException(
        "RESOURCE_NOT_FOUND", HttpStatus.NOT_FOUND, "Withdrawal evidence was not found.");
  }

  record WithdrawalResponse(
      UUID withdrawalId,
      long chainId,
      String tokenAddress,
      int tokenDecimals,
      String tokenSymbol,
      String destination,
      String amountAtomic,
      String status,
      UUID freezeJournalId,
      UUID releaseJournalId,
      UUID settlementJournalId,
      UUID reorgJournalId,
      UUID operationId,
      String transactionHash,
      BigInteger receiptBlockNumber,
      String receiptBlockHash,
      UUID reconciliationCaseId,
      String failureCode,
      Instant createdAt,
      Instant updatedAt,
      List<TimelineResponse> timeline) {
    static WithdrawalResponse from(Withdrawal withdrawal, Asset asset) {
      return new WithdrawalResponse(
          withdrawal.id(),
          withdrawal.chainId().value(),
          asset.tokenAddress().canonical(),
          asset.decimals(),
          asset.symbol(),
          withdrawal.destination().canonical(),
          withdrawal.amount().value(),
          withdrawal.status().name(),
          withdrawal.freezeJournalId(),
          withdrawal.releaseJournalId(),
          withdrawal.settlementJournalId(),
          withdrawal.reorgJournalId(),
          withdrawal.operationId(),
          withdrawal.transactionHash() == null
              ? null
              : withdrawal.transactionHash().value(),
          withdrawal.receiptBlockNumber(),
          withdrawal.receiptBlockHash(),
          withdrawal.reconciliationCaseId(),
          withdrawal.failureCode(),
          withdrawal.createdAt(),
          withdrawal.updatedAt(),
          withdrawal.timeline().stream().map(TimelineResponse::from).toList());
    }
  }

  record TimelineResponse(UUID eventId, String status, Instant occurredAt, String evidence) {
    static TimelineResponse from(io.sentinelpay.funds.WithdrawalTimelineEntry entry) {
      return new TimelineResponse(
          entry.id(), entry.status().name(), entry.occurredAt(), entry.evidence());
    }
  }

  record OperationResponse(
      UUID operationId,
      String operationType,
      String intentHash,
      String status,
      List<AttemptResponse> attempts) {
    static OperationResponse from(
        TransactionOperation operation, List<TransactionAttempt> attempts) {
      return new OperationResponse(
          operation.id(),
          operation.type().name(),
          operation.intentHash(),
          operation.status().name(),
          attempts.stream().map(AttemptResponse::from).toList());
    }
  }

  record AttemptResponse(
      UUID attemptId,
      int sequence,
      BigInteger nonce,
      String status,
      String transactionHash,
      BigInteger gasLimit,
      BigInteger maxPriorityFeePerGas,
      BigInteger maxFeePerGas,
      UUID replacesAttemptId,
      String provider,
      String failureCode,
      Instant createdAt,
      Instant updatedAt) {
    static AttemptResponse from(TransactionAttempt attempt) {
      return new AttemptResponse(
          attempt.id(),
          attempt.sequence(),
          attempt.nonce(),
          attempt.status().name(),
          attempt.transactionHash() == null ? null : attempt.transactionHash().value(),
          attempt.gasLimit(),
          attempt.maxPriorityFeePerGas(),
          attempt.maxFeePerGas(),
          attempt.replacesAttemptId(),
          attempt.providerHost(),
          attempt.failureCode(),
          attempt.createdAt(),
          attempt.updatedAt());
    }
  }

  record ReconciliationResponse(
      UUID caseId,
      UUID withdrawalId,
      String reason,
      String status,
      String evidence,
      Instant openedAt,
      Instant updatedAt) {
    static ReconciliationResponse from(ReconciliationCase reconciliationCase) {
      return new ReconciliationResponse(
          reconciliationCase.id(),
          reconciliationCase.withdrawalId(),
          reconciliationCase.reason().name(),
          reconciliationCase.status().name(),
          reconciliationCase.evidence(),
          reconciliationCase.openedAt(),
          reconciliationCase.updatedAt());
    }
  }
}
