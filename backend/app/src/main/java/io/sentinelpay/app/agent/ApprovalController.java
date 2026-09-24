package io.sentinelpay.app.agent;

import io.sentinelpay.agent.approval.ApprovalRequest;
import io.sentinelpay.agent.approval.ApprovalService;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.payment.MerchantId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Approval endpoints. Creation happens through the copilot tool; humans only read and decide.
 * Approving records the decision for a controlled follow-up; nothing here executes an asset move.
 */
@RestController
@RequestMapping("/api/v1/approval-requests")
class ApprovalController {
  private final ApprovalService approvals;

  ApprovalController(ApprovalService approvals) {
    this.approvals = approvals;
  }

  @GetMapping
  List<ApprovalRequestResponse> list(HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    MerchantId merchantId = soleMerchantScope(actor);
    return approvals.findByMerchantId(actor, merchantId.value()).stream()
        .map(ApprovalRequestResponse::from)
        .toList();
  }

  @GetMapping("/{approvalId}")
  ApprovalRequestResponse get(@PathVariable String approvalId, HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    return ApprovalRequestResponse.from(find(actor, approvalId));
  }

  @PostMapping("/{approvalId}/approve")
  ApprovalRequestResponse approve(
      @PathVariable String approvalId,
      @Valid @RequestBody DecisionRequest request,
      HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    return ApprovalRequestResponse.from(
        approvals.decide(actor, parseApprovalId(approvalId), true, request.note()));
  }

  @PostMapping("/{approvalId}/reject")
  ApprovalRequestResponse reject(
      @PathVariable String approvalId,
      @Valid @RequestBody DecisionRequest request,
      HttpServletRequest servletRequest) {
    ActorPrincipal actor = requireActor(servletRequest);
    return ApprovalRequestResponse.from(
        approvals.decide(actor, parseApprovalId(approvalId), false, request.note()));
  }

  private ApprovalRequest find(ActorPrincipal actor, String approvalId) {
    return approvals
        .find(actor, parseApprovalId(approvalId))
        .orElseThrow(
            () ->
                new ApiException(
                    "RESOURCE_NOT_FOUND", HttpStatus.NOT_FOUND, "Approval request was not found."));
  }

  private static UUID parseApprovalId(String approvalId) {
    try {
      return UUID.fromString(approvalId);
    } catch (IllegalArgumentException exception) {
      throw new ApiException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "Approval ID must be a UUID.");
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
          "A single merchant scope is required for approval requests.");
    }
    return new MerchantId(merchantScopes.getFirst());
  }

  record DecisionRequest(String note) {}

  record ApprovalRequestResponse(
      UUID id,
      String merchantId,
      String targetType,
      UUID targetId,
      String actionType,
      String reason,
      String requestedBy,
      String status,
      Instant requestedAt,
      Instant expiresAt,
      Instant decidedAt,
      String decidedBy,
      String decisionNote) {
    static ApprovalRequestResponse from(ApprovalRequest request) {
      return new ApprovalRequestResponse(
          request.id(),
          request.merchantId(),
          request.targetType().name(),
          request.targetId(),
          request.actionType().name(),
          request.reason(),
          request.requestedBy(),
          request.status().name(),
          request.requestedAt(),
          request.expiresAt(),
          request.decidedAt(),
          request.decidedBy(),
          request.decisionNote());
    }
  }
}
