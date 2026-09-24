package io.sentinelpay.app.payment;

import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.model.AtomicAmount;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.model.IdempotencyKey;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.domain.payment.Token;
import io.sentinelpay.payment.CreatePaymentCommand;
import io.sentinelpay.payment.PaymentApplicationService;
import io.sentinelpay.payment.PaymentSubmissionService;
import io.sentinelpay.reconciliation.ReconciliationReason;
import io.sentinelpay.reconciliation.ReconciliationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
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

@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {
  private final PaymentApplicationService payments;
  private final PaymentSubmissionService submissions;
  private final ReconciliationService reconciliation;
  private final OperationalObservation observations;

  PaymentController(
      PaymentApplicationService payments,
      PaymentSubmissionService submissions,
      ReconciliationService reconciliation,
      OperationalObservation observations) {
    this.payments = payments;
    this.submissions = submissions;
    this.reconciliation = reconciliation;
    this.observations = observations;
  }

  @PostMapping
  ResponseEntity<PaymentResponse> create(
      @RequestHeader("Idempotency-Key") String idempotencyKey,
      @Valid @RequestBody CreatePaymentRequest request,
      HttpServletRequest servletRequest) {
    return observations.observe(
        "sentinelpay.payment.orchestration",
        "create",
        () -> {
          ActorPrincipal actor = requireActor(servletRequest);
          MerchantId merchantId = soleMerchantScope(actor);
          var result =
              payments.create(
                  actor,
                  new CreatePaymentCommand(
                      merchantId,
                      new IdempotencyKey(idempotencyKey),
                      new ChainId(request.chainId()),
                      new Token(
                          EvmAddress.parse(request.tokenAddress()), request.tokenDecimals()),
                      new AtomicAmount(request.amountAtomic()),
                      EvmAddress.parse(request.recipient())));
          return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
              .body(PaymentResponse.from(result.payment()));
        });
  }

  @GetMapping("/{paymentId}")
  PaymentResponse get(@PathVariable String paymentId, HttpServletRequest servletRequest) {
    return find(paymentId, servletRequest);
  }

  /** Merchant-scoped listing for the operations console, newest first. */
  @GetMapping
  java.util.List<PaymentResponse> list(HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchantId = soleMerchantScope(actor);
    return payments.list(actor, merchantId.value()).stream().map(PaymentResponse::from).toList();
  }

  @GetMapping("/{paymentId}/timeline")
  java.util.List<PaymentResponse.TimelineEventResponse> timeline(
      @PathVariable String paymentId, HttpServletRequest servletRequest) {
    return find(paymentId, servletRequest).timeline();
  }

  @PostMapping("/{paymentId}/submit")
  PaymentResponse submit(@PathVariable String paymentId, HttpServletRequest servletRequest) {
    return observations.observe(
        "sentinelpay.payment.orchestration",
        "submit",
        () -> {
          ActorPrincipal actor = requireActor(servletRequest);
          MerchantId merchantId = soleMerchantScope(actor);
          return submissions
              .submit(
                  actor,
                  merchantId,
                  new io.sentinelpay.domain.payment.PaymentId(parsePaymentId(paymentId)))
              .map(PaymentResponse::from)
              .orElseThrow(
                  () ->
                      new ApiException(
                          "RESOURCE_NOT_FOUND",
                          HttpStatus.NOT_FOUND,
                          "Payment was not found."));
        });
  }

  /** Opens the single reconciliation case for a payment; it never retries or moves an asset. */
  @PostMapping("/{paymentId}/reconcile")
  ResponseEntity<ReconciliationCaseResponse> reconcile(
      @PathVariable String paymentId, HttpServletRequest servletRequest) {
    return observations.observe(
        "sentinelpay.reconciliation.operation",
        "open",
        () -> {
          ActorPrincipal actor = requireActor(servletRequest);
          MerchantId merchantId = soleMerchantScope(actor);
          var reconciliationCase =
              reconciliation
                  .open(
                      actor,
                      merchantId,
                      new io.sentinelpay.domain.payment.PaymentId(parsePaymentId(paymentId)),
                      ReconciliationReason.MANUAL_REQUEST,
                      "manual-request:actor=" + actor.actorId())
                  .orElseThrow(
                      () ->
                          new ApiException(
                              "RESOURCE_NOT_FOUND",
                              HttpStatus.NOT_FOUND,
                              "Payment was not found."));
          return ResponseEntity.status(HttpStatus.CREATED)
              .body(
                  ReconciliationCaseResponse.from(
                      reconciliationCase,
                      reconciliation.actionsFor(actor, reconciliationCase.id())));
        });
  }

  /** Returns the single open reconciliation case for a payment, for the payment detail console. */
  @GetMapping("/{paymentId}/reconciliation-case")
  ReconciliationCaseResponse openReconciliationCase(
      @PathVariable String paymentId, HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchantId = soleMerchantScope(actor);
    find(paymentId, servletRequest);
    var reconciliationCase =
        reconciliation
            .findOpenByPaymentId(
                actor, merchantId, new io.sentinelpay.domain.payment.PaymentId(parsePaymentId(paymentId)))
            .orElseThrow(
                () ->
                    new ApiException(
                        "RESOURCE_NOT_FOUND",
                        HttpStatus.NOT_FOUND,
                        "No open reconciliation case for this payment."));
    return ReconciliationCaseResponse.from(
        reconciliationCase, reconciliation.actionsFor(actor, reconciliationCase.id()));
  }

  private PaymentResponse find(String paymentId, HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchantId = soleMerchantScope(actor);
    return payments
        .find(actor, merchantId.value(), parsePaymentId(paymentId))
        .map(PaymentResponse::from)
        .orElseThrow(
            () ->
                new ApiException(
                    "RESOURCE_NOT_FOUND", HttpStatus.NOT_FOUND, "Payment was not found."));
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
          "A single merchant scope is required for this payment request.");
    }
    return new MerchantId(merchantScopes.getFirst());
  }

  private static UUID parsePaymentId(String paymentId) {
    try {
      return UUID.fromString(paymentId);
    } catch (IllegalArgumentException exception) {
      throw new ApiException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "Payment ID must be a UUID.");
    }
  }
}
