package io.sentinelpay.app.agent;

import io.sentinelpay.agent.answer.Citation;
import io.sentinelpay.agent.answer.CopilotAnswer;
import io.sentinelpay.agent.copilot.CopilotService;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiException;
import io.sentinelpay.app.observability.TraceIdFilter;
import io.sentinelpay.domain.access.ActorPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Copilot endpoint. Answers are evidence-only; the endpoint can never mutate payment state. */
@RestController
@RequestMapping("/api/v1/operations/copilot")
class CopilotController {
  private final CopilotService copilot;

  CopilotController(CopilotService copilot) {
    this.copilot = copilot;
  }

  @PostMapping("/query")
  CopilotQueryResponse query(
      @Valid @RequestBody CopilotQueryRequest request, HttpServletRequest servletRequest) {
    ActorPrincipal actor =
        RequestActorPrincipal.find(servletRequest)
            .orElseThrow(
                () ->
                    new ApiException(
                        "UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "Authentication is required."));
    String traceId =
        Objects.toString(servletRequest.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE), "unknown");
    CopilotAnswer answer = copilot.query(actor, request.conversationId(), request.question(), traceId);
    return CopilotQueryResponse.from(request.conversationId(), traceId, answer);
  }

  record CopilotQueryRequest(@NotBlank String conversationId, @NotBlank String question) {}

  record CitationResponse(String type, String id) {
    static CitationResponse from(Citation citation) {
      return new CitationResponse(citation.type(), citation.id());
    }
  }

  record CopilotQueryResponse(
      String conversationId,
      String traceId,
      String summary,
      List<String> facts,
      List<String> inference,
      String recommendedAction,
      List<CitationResponse> citations,
      boolean requiresHumanApproval) {
    static CopilotQueryResponse from(String conversationId, String traceId, CopilotAnswer answer) {
      return new CopilotQueryResponse(
          conversationId,
          traceId,
          answer.summary(),
          answer.facts(),
          answer.inference(),
          answer.recommendedAction(),
          answer.citations().stream().map(CitationResponse::from).toList(),
          answer.requiresHumanApproval());
    }
  }
}
