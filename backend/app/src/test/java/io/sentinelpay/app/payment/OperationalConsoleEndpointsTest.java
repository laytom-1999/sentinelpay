package io.sentinelpay.app.payment;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class OperationalConsoleEndpointsTest {
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal OPS_OPERATOR =
      new ActorPrincipal(
          "ops-operator",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_OPERATOR),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Autowired private MockMvc mockMvc;

  @Test
  void merchantScopedListingShowsCreatedPaymentsForTheConsole() throws Exception {
    mockMvc.perform(post("/api/v1/payments")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT)
            .header("Idempotency-Key", "console-list-key-00001")
            .contentType("application/json")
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
        .andExpect(status().isCreated());

    mockMvc.perform(get("/api/v1/payments")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].merchantId").value("demo-merchant"))
        .andExpect(jsonPath("$[0].status").exists());
  }

  @Test
  void paymentDetailLinksToItsOpenReconciliationCase() throws Exception {
    String paymentId = createPayment("console-case-key-00001");

    mockMvc.perform(post("/api/v1/payments/{paymentId}/reconcile", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPS_OPERATOR))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.reason").value("MANUAL_REQUEST"));

    mockMvc.perform(get("/api/v1/payments/{paymentId}/reconciliation-case", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPS_OPERATOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.paymentId").value(paymentId))
        .andExpect(jsonPath("$.status").value("OPEN"));

    mockMvc.perform(get("/api/v1/reconciliation-cases")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPS_OPERATOR))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].paymentId").exists());
  }

  @Test
  void reportsMissingOpenCaseInsteadOfSilentSuccess() throws Exception {
    String paymentId = createPayment("console-case-key-00002");

    mockMvc.perform(get("/api/v1/payments/{paymentId}/reconciliation-case", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPS_OPERATOR))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  private String createPayment(String idempotencyKey) throws Exception {
    String response = mockMvc.perform(post("/api/v1/payments")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT)
            .header("Idempotency-Key", idempotencyKey)
            .contentType("application/json")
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
    return com.fasterxml.jackson.databind.json.JsonMapper.builder().build()
        .readTree(response)
        .path("id")
        .asText();
  }
}
