package io.sentinelpay.app.payment;

import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.chain.transaction.ChainTransaction;
import io.sentinelpay.chain.transaction.ChainTransactionStore;
import io.sentinelpay.chain.transaction.TransactionAttempt;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.payment.MerchantId;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Merchant-scoped chain transaction evidence for the operations console. */
@RestController
@RequestMapping("/api/v1/transactions")
class TransactionController {
  private final ChainTransactionStore transactions;
  private final TransactionRuntimeStore runtime;
  private final AuthorizationService authorization;

  TransactionController(
      ChainTransactionStore transactions,
      TransactionRuntimeStore runtime,
      AuthorizationService authorization) {
    this.transactions = transactions;
    this.runtime = runtime;
    this.authorization = authorization;
  }

  /** Append-only submission evidence. Raw signed bytes remain inside the backend boundary. */
  @GetMapping("/operations")
  List<TransactionOperationResponse> operations(
      @RequestParam UUID paymentId, HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchantId = soleMerchantScope(actor);
    authorization.authorize(actor, merchantId.value(), AccessAction.READ_PAYMENT);
    return runtime.findOperations("PAYMENT", paymentId).stream()
        .filter(operation -> operation.merchantId().equals(merchantId))
        .map(
            operation ->
                TransactionOperationResponse.from(
                    operation, runtime.findAttempts(operation.id())))
        .toList();
  }

  @GetMapping
  List<TransactionResponse> list(HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchantId = soleMerchantScope(actor);
    authorization.authorize(actor, merchantId.value(), AccessAction.READ_PAYMENT);
    return transactions.findByMerchantId(merchantId.value()).stream()
        .map(TransactionResponse::from)
        .toList();
  }

  private static ActorPrincipal requireActor(HttpServletRequest request) {
    return RequestActorPrincipal.find(request)
        .orElseThrow(
            () ->
                new ApiException(
                    "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "Authentication is required."));
  }

  private static MerchantId soleMerchantScope(ActorPrincipal actor) {
    var merchantScopes = actor.merchantScopes().stream().filter(scope -> !scope.equals("*")).toList();
    if (merchantScopes.size() != 1) {
      throw new ApiException(
          "INVALID_REQUEST",
          HttpStatus.BAD_REQUEST,
          "A single merchant scope is required for this transaction request.");
    }
    return new MerchantId(merchantScopes.getFirst());
  }

  record TransactionResponse(
      UUID paymentId,
      long chainId,
      String transactionHash,
      String signerAddress,
      BigInteger nonce,
      String status,
      Instant submittedAt,
      BigInteger blockNumber,
      String blockHash,
      String failureCode) {
    static TransactionResponse from(ChainTransaction transaction) {
      return new TransactionResponse(
          transaction.paymentId().value(),
          transaction.chainId().value(),
          transaction.transactionHash().value(),
          transaction.signerAddress().canonical(),
          transaction.nonce(),
          transaction.status().name(),
          transaction.submittedAt(),
          transaction.blockNumber(),
          transaction.blockHash(),
          transaction.failureCode());
    }
  }

  record TransactionOperationResponse(
      UUID operationId,
      UUID paymentId,
      String operationType,
      long chainId,
      String signerAddress,
      String targetAddress,
      String intentHash,
      String status,
      Instant createdAt,
      List<TransactionAttemptResponse> attempts) {
    static TransactionOperationResponse from(
        TransactionOperation operation, List<TransactionAttempt> attempts) {
      return new TransactionOperationResponse(
          operation.id(),
          operation.aggregateId(),
          operation.type().name(),
          operation.chainId().value(),
          operation.signerAddress().canonical(),
          operation.targetAddress().canonical(),
          operation.intentHash(),
          operation.status().name(),
          operation.createdAt(),
          attempts.stream().map(TransactionAttemptResponse::from).toList());
    }
  }

  record TransactionAttemptResponse(
      UUID attemptId,
      int sequence,
      BigInteger nonce,
      String status,
      String unsignedPayloadHash,
      String signedPayloadHash,
      String transactionHash,
      BigInteger gasLimit,
      BigInteger maxPriorityFeePerGas,
      BigInteger maxFeePerGas,
      UUID replacesAttemptId,
      String provider,
      String failureCode,
      Instant createdAt,
      Instant updatedAt) {
    static TransactionAttemptResponse from(TransactionAttempt attempt) {
      return new TransactionAttemptResponse(
          attempt.id(),
          attempt.sequence(),
          attempt.nonce(),
          attempt.status().name(),
          attempt.unsignedPayloadHash(),
          attempt.signedPayloadHash(),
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
}
