package io.sentinelpay.app.payment;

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
class PaymentControllerTest {
  private static final ActorPrincipal MERCHANT =
      new ActorPrincipal(
          "merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final ActorPrincipal OTHER_MERCHANT =
      new ActorPrincipal(
          "other-merchant-api",
          ActorType.SERVICE_ACCOUNT,
          Set.of(ActorRole.MERCHANT_API),
          Set.of("other-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;

  @Test
  void createsReplaysAndReadsAMerchantScopedPayment() throws Exception {
    String idempotencyKey = "payment-controller-key-00001";

    String firstResponse = mockMvc.perform(create(idempotencyKey, "12500000"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.status").value("CREATED"))
        .andExpect(jsonPath("$.amountAtomic").value("12500000"))
        .andExpect(jsonPath("$.paymentReference").isNotEmpty())
        .andReturn()
        .getResponse()
        .getContentAsString();
    JsonNode first = objectMapper.readTree(firstResponse);
    String paymentId = first.path("id").asText();

    mockMvc.perform(create(idempotencyKey, "12500000"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(paymentId));

    mockMvc.perform(get("/api/v1/payments/{paymentId}", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(paymentId))
        .andExpect(jsonPath("$.timeline[0].type").value("PAYMENT_CREATED"));

    mockMvc.perform(get("/api/v1/payments/{paymentId}/timeline", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].type").value("PAYMENT_CREATED"));
  }

  @Test
  void returnsAStableConflictForTheSameKeyWithDifferentPayload() throws Exception {
    String idempotencyKey = "payment-controller-key-00002";
    mockMvc.perform(create(idempotencyKey, "12500000")).andExpect(status().isCreated());

    mockMvc.perform(create(idempotencyKey, "12500001"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
  }

  @Test
  void doesNotRevealAPaymentOutsideTheAuthenticatedMerchantScope() throws Exception {
    String response = mockMvc.perform(create("payment-controller-key-00003", "12500000"))
        .andExpect(status().isCreated())
        .andReturn()
        .getResponse()
        .getContentAsString();
    String paymentId = objectMapper.readTree(response).path("id").asText();

    mockMvc.perform(get("/api/v1/payments/{paymentId}", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OTHER_MERCHANT))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void rejectsPaymentRequestsWithoutAnAuthenticatedPrincipal() throws Exception {
    mockMvc.perform(post("/api/v1/payments")
            .header("Idempotency-Key", "payment-controller-key-00004")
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
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void rejectsSubmissionWhenTheDefaultProfileHasNoEnabledChainGateway() throws Exception {
    String response = mockMvc.perform(create("payment-controller-key-00005", "12500000"))
        .andExpect(status().isCreated())
        .andReturn()
        .getResponse()
        .getContentAsString();
    String paymentId = objectMapper.readTree(response).path("id").asText();

    mockMvc.perform(post("/api/v1/payments/{paymentId}/submit", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("CHAIN_SUBMISSION_DISABLED"));

    mockMvc.perform(get("/api/v1/payments/{paymentId}", paymentId)
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("CREATED"));
  }

  private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder create(
      String idempotencyKey, String amountAtomic) {
    return post("/api/v1/payments")
        .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT)
        .header("Idempotency-Key", idempotencyKey)
        .contentType(MediaType.APPLICATION_JSON)
        .content(
            """
            {
              "chainId": 31337,
              "tokenAddress": "0x1111111111111111111111111111111111111111",
              "tokenDecimals": 6,
              "amountAtomic": "%s",
              "recipient": "0x2222222222222222222222222222222222222222"
            }
            """.formatted(amountAtomic));
  }
}
