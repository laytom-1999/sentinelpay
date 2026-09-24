package io.sentinelpay.app.agent;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class ApprovalEndpointTest {
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal OPS_VIEWER =
      new ActorPrincipal(
          "demo-ops-viewer",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_VIEWER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal APPROVER =
      new ActorPrincipal(
          "demo-approver",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.APPROVER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @Test
  void copilotCreatesPendingApprovalAndOnlyApproversDecideIt() throws Exception {
    String paymentId = createPayment("approval-endpoint-key-00001");

    String copilotResponse = mockMvc.perform(post("/api/v1/operations/copilot/query")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPS_VIEWER)
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {
                  "conversationId": "approval-conversation-1",
                  "question": "Please create an approval request with action BOUNDED_RESCAN for payment %s because the receipt is missing"
                }
                """.formatted(paymentId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.citations[0].type").value("payment"))
        .andReturn()
        .getResponse()
        .getContentAsString();
    JsonNode copilotAnswer = objectMapper.readTree(copilotResponse);
    String approvalReference = copilotAnswer.path("facts").path(0).asText();

    String listResponse = mockMvc.perform(get("/api/v1/approval-requests")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, APPROVER))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].status").value("PENDING_APPROVAL"))
        .andExpect(jsonPath("$[0].expiresAt").isNotEmpty())
        .andExpect(jsonPath("$[0].actionType").value("BOUNDED_RESCAN"))
        .andExpect(jsonPath("$[0].targetId").value(paymentId))
        .andReturn()
        .getResponse()
        .getContentAsString();
    String approvalId = objectMapper.readTree(listResponse).path(0).path("id").asText();

    // The copilot answer names the created request; the audit trail keeps them linked.
    org.junit.jupiter.api.Assertions.assertTrue(approvalReference.contains("PENDING_APPROVAL"));

    // Merchant identities can never approve, and the denial does not reveal the resource.
    mockMvc.perform(post("/api/v1/approval-requests/{approvalId}/approve", approvalId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"note\":\"please\"}"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

    mockMvc.perform(post("/api/v1/approval-requests/{approvalId}/approve", approvalId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, APPROVER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"note\":\"Checked the RPC; safe to rescan\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("APPROVED"))
        .andExpect(jsonPath("$.decidedBy").value("demo-approver"));

    // A decided approval cannot be decided again.
    mockMvc.perform(post("/api/v1/approval-requests/{approvalId}/reject", approvalId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, APPROVER)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"note\":\"changed my mind\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INVALID_APPROVAL_TRANSITION"));
  }

  private String createPayment(String idempotencyKey) throws Exception {
    String response = mockMvc.perform(post("/api/v1/payments")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT)
            .header("Idempotency-Key", idempotencyKey)
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {
                  "chainId": 31337,
                  "tokenAddress": "0x1111111111111111111111111111111111111111",
                  "tokenDecimals": 6,
                  "amountAtomic": "12500000",
                  "recipient": "0x2222222222222222222222222222222222222222"
                }
                """))
        .andExpect(status().isCreated())
        .andReturn()
        .getResponse()
        .getContentAsString();
    return objectMapper.readTree(response).path("id").asText();
  }
}
