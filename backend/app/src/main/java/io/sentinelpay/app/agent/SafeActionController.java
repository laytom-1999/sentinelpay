package io.sentinelpay.app.agent;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.sentinelpay.agent.action.SafeErc20Action;
import io.sentinelpay.agent.action.SafeErc20ActionService;
import io.sentinelpay.agent.action.SafeErc20TransferDraft;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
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

/** Dedicated asset-moving API. It is intentionally separate from the read-only Agent tool registry. */
@RestController
@RequestMapping("/api/v1/safe-actions/erc20-transfers")
class SafeActionController {
  private final SafeErc20ActionService actions;

  SafeActionController(SafeErc20ActionService actions) {
    this.actions = actions;
  }

  @PostMapping
  ResponseEntity<SafeActionResponse> draft(
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @Valid @RequestBody DraftRequest request,
      HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchant = soleMerchantScope(actor);
    SafeErc20Action action =
        actions.draft(
            actor,
            new IdempotencyKey(idempotencyKey),
            new SafeErc20TransferDraft(
                merchant,
                new ChainId(request.chainId()),
                EvmAddress.parse(request.signerAddress()),
                EvmAddress.parse(request.tokenAddress()),
                EvmAddress.parse(request.recipient()),
                new AtomicAmount(request.amountAtomic())));
    return ResponseEntity.status(HttpStatus.CREATED).body(SafeActionResponse.from(action));
  }

  @GetMapping("/{actionId}")
  SafeActionResponse get(@PathVariable UUID actionId, HttpServletRequest request) {
    ActorPrincipal actor = requireActor(request);
    MerchantId merchant = soleMerchantScope(actor);
    return actions
        .find(actor, merchant, actionId)
        .map(SafeActionResponse::from)
        .orElseThrow(SafeActionController::notFound);
  }

  @PostMapping("/{actionId}/approval")
  SafeActionResponse approve(
      @PathVariable UUID actionId,
      @Valid @RequestBody ApprovalRequest request,
      HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchant = soleMerchantScope(actor);
    return SafeActionResponse.from(
        actions.approve(actor, merchant, actionId, request.approvalPayloadHash()));
  }

  @PostMapping("/{actionId}/execution")
  SafeActionResponse execute(@PathVariable UUID actionId, HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchant = soleMerchantScope(actor);
    return SafeActionResponse.from(actions.execute(actor, merchant, actionId));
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
          "A single merchant scope is required for this safe action request.");
    }
    return new MerchantId(scopes.getFirst());
  }

  private static ApiException notFound() {
    return new ApiException(
        "RESOURCE_NOT_FOUND", HttpStatus.NOT_FOUND, "Safe action evidence was not found.");
  }

  static final class DraftRequest {
    @Positive private final long chainId;
    @NotBlank private final String signerAddress;
    @NotBlank private final String tokenAddress;
    @NotBlank private final String recipient;
    @NotBlank private final String amountAtomic;

    @JsonCreator
    DraftRequest(
        @JsonProperty("chainId") long chainId,
        @JsonProperty("signerAddress") String signerAddress,
        @JsonProperty("tokenAddress") String tokenAddress,
        @JsonProperty("recipient") String recipient,
        @JsonProperty("amountAtomic") String amountAtomic) {
      this.chainId = chainId;
      this.signerAddress = signerAddress;
      this.tokenAddress = tokenAddress;
      this.recipient = recipient;
      this.amountAtomic = amountAtomic;
    }

    @JsonAnySetter
    void rejectUnknownField(String field, Object value) {
      throw new IllegalArgumentException("Unsupported safe action field: " + field);
    }

    long chainId() {
      return chainId;
    }

    String signerAddress() {
      return signerAddress;
    }

    String tokenAddress() {
      return tokenAddress;
    }

    String recipient() {
      return recipient;
    }

    String amountAtomic() {
      return amountAtomic;
    }
  }

  record ApprovalRequest(@NotBlank String approvalPayloadHash) {}

  record SafeActionResponse(
      UUID actionId,
      String actionType,
      String status,
      String policyVersion,
      long chainId,
      String signerAddress,
      String tokenAddress,
      String recipient,
      String amountAtomic,
      UUID withdrawalId,
      UUID operationId,
      String calldata,
      BigInteger nonce,
      BigInteger gasLimit,
      BigInteger maxPriorityFeePerGas,
      BigInteger maxFeePerGas,
      String unsignedPayloadHash,
      BigInteger simulationBlockNumber,
      String simulationReturnData,
      Instant simulatedAt,
      String approvalPayloadHash,
      Instant expiresAt,
      String approvedBy,
      Instant approvedAt,
      String executedBy,
      String executionOutcome,
      String transactionHash,
      String failureCode,
      Instant createdAt,
      Instant updatedAt) {
    static SafeActionResponse from(SafeErc20Action action) {
      var prepared = action.preparedTransaction();
      var simulation = action.simulation();
      return new SafeActionResponse(
          action.id(),
          "ERC20_TRANSFER",
          action.status().name(),
          action.policyVersion(),
          action.draft().chainId().value(),
          action.draft().signerAddress().canonical(),
          action.draft().tokenAddress().canonical(),
          action.draft().recipient().canonical(),
          action.draft().amount().value(),
          action.withdrawalId(),
          action.operationId(),
          prepared == null ? null : prepared.calldata(),
          prepared == null ? null : prepared.nonce(),
          prepared == null ? null : prepared.gasLimit(),
          prepared == null ? null : prepared.maxPriorityFeePerGas(),
          prepared == null ? null : prepared.maxFeePerGas(),
          prepared == null ? null : prepared.unsignedPayloadHash(),
          simulation == null ? null : simulation.blockNumber(),
          simulation == null ? null : simulation.returnData(),
          simulation == null ? null : simulation.simulatedAt(),
          action.approvalPayloadHash(),
          action.expiresAt(),
          action.approvedBy(),
          action.approvedAt(),
          action.executedBy(),
          action.executionOutcome(),
          action.transactionHash(),
          action.failureCode(),
          action.createdAt(),
          action.updatedAt());
    }
  }
}
