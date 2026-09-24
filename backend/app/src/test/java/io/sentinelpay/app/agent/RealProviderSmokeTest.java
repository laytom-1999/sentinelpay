package io.sentinelpay.app.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.agent.audit.AgentAuditStore;
import io.sentinelpay.agent.copilot.ChatModel;
import io.sentinelpay.agent.copilot.ChatRequest;
import io.sentinelpay.agent.copilot.CopilotService;
import io.sentinelpay.agent.tool.AgentToolRegistry;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** Explicit, billable smoke test; never runs in the keyless default build. */
@SpringBootTest
@ActiveProfiles("real-provider")
@EnabledIfEnvironmentVariable(named = "SENTINELPAY_AI_API_KEY", matches = ".+")
class RealProviderSmokeTest {
  private static final ActorPrincipal OPS_VIEWER =
      new ActorPrincipal(
          "real-provider-smoke",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_VIEWER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Autowired private CopilotService copilot;
  @Autowired private ChatModel model;
  @Autowired private AgentToolRegistry tools;
  @Autowired private AgentAuditStore audits;

  @Test
  void completesStructuredRagAnswer() {
    var answer =
        copilot.query(
            OPS_VIEWER,
            "real-provider-rag-smoke",
            "How should an operator handle a delayed receipt and confirmation evidence?",
            "real-provider-rag-trace");

    assertFalse(answer.summary().isBlank());
    assertTrue(answer.hasEvidence());
    assertFalse(answer.citations().isEmpty());
    assertTrue(answer.citations().stream().allMatch(citation -> citation.type().equals("runbook")));
    assertEquals("ANSWERED", audits.entries().getLast().outcome());
  }

  @Test
  void returnsAnAllowListedNativeToolCall() {
    var response =
        model.respond(
            new ChatRequest(
                "Call search_runbook exactly once. Do not answer directly.",
                "Find the receipt-delay runbook.",
                List.of(),
                List.of()));

    assertTrue(response.wantsTools());
    assertTrue(
        response.toolCalls().stream().allMatch(call -> tools.toolNames().contains(call.name())));
  }
}
