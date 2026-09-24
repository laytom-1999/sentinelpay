package io.sentinelpay.app.payment;

import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.app.observability.OperationalObservation;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.payment.MerchantId;
import io.sentinelpay.reconciliation.ReconciliationCase;
import io.sentinelpay.reconciliation.ReconciliationCaseStatus;
import io.sentinelpay.reconciliation.ReconciliationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Case reads and audited human actions. No endpoint here can resubmit a transaction. */
@RestController
@RequestMapping("/api/v1/reconciliation-cases")
class ReconciliationController {
  private final ReconciliationService reconciliation;
  private final OperationalObservation observations;

  ReconciliationController(
      ReconciliationService reconciliation, OperationalObservation observations) {
    this.reconciliation = reconciliation;
    this.observations = observations;
  }

  @GetMapping("/{caseId}")
  ReconciliationCaseResponse get(@PathVariable String caseId, HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    ReconciliationCase reconciliationCase = find(actor, caseId);
    return ReconciliationCaseResponse.from(
        reconciliationCase, reconciliation.actionsFor(actor, reconciliationCase.id()));
  }

  /** Merchant-scoped listing for the operations console, newest first. */
  @GetMapping
  List<ReconciliationCaseResponse> list(HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchantId = soleMerchantScope(actor);
    return reconciliation.findByMerchantId(actor, merchantId).stream()
        .map(reconciliationCase ->
            ReconciliationCaseResponse.from(
                reconciliationCase, reconciliation.actionsFor(actor, reconciliationCase.id())))
        .toList();
  }

  @PostMapping("/{caseId}/actions")
  ReconciliationCaseResponse recordAction(
      @PathVariable String caseId,
      @Valid @RequestBody ActionRequest request,
      HttpServletRequest servletRequest) {
    return observations.observe(
        "sentinelpay.reconciliation.operation",
        "recordAction",
        () -> {
          ActorPrincipal actor = requireActor(servletRequest);
          ReconciliationCaseStatus target = parseStatus(request.action());
          ReconciliationCase updated =
              reconciliation.applyAction(actor, parseCaseId(caseId), target, request.note());
          return ReconciliationCaseResponse.from(
              updated, reconciliation.actionsFor(actor, updated.id()));
        });
  }

  private ReconciliationCase find(ActorPrincipal actor, String caseId) {
    return reconciliation
        .find(actor, parseCaseId(caseId))
        .orElseThrow(
            () ->
                new ApiException(
                    "RESOURCE_NOT_FOUND", HttpStatus.NOT_FOUND, "Reconciliation case was not found."));
  }

  private static ReconciliationCaseStatus parseStatus(String action) {
    try {
      return ReconciliationCaseStatus.valueOf(action);
    } catch (IllegalArgumentException | NullPointerException exception) {
      throw new ApiException(
          "INVALID_REQUEST", HttpStatus.BAD_REQUEST, "Unknown reconciliation action: " + action);
    }
  }

  private static UUID parseCaseId(String caseId) {
    try {
      return UUID.fromString(caseId);
    } catch (IllegalArgumentException exception) {
      throw new ApiException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "Case ID must be a UUID.");
    }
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
          "A single merchant scope is required for this reconciliation request.");
    }
    return new MerchantId(merchantScopes.getFirst());
  }

  record ActionRequest(@NotNull String action, String note) {}
}
