package io.sentinelpay.app.payment;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.chain.gateway.TransactionCall;
import io.sentinelpay.chain.transaction.TransactionOperation;
import io.sentinelpay.chain.transaction.TransactionOperationType;
import io.sentinelpay.chain.transaction.TransactionRuntimeStore;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import io.sentinelpay.domain.payment.MerchantId;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class TransactionControllerTest {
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
  @Autowired private TransactionRuntimeStore runtime;

  @Test
  void listsMerchantScopedTransactionsWithoutLeakingOtherTenants() throws Exception {
    String createResponse = mockMvc.perform(post("/api/v1/payments")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT)
            .header("Idempotency-Key", "transaction-list-key-00001")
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
    String paymentId = objectMapper.readTree(createResponse).path("id").asText();

    // A payment that never reached submission exposes no chain transaction.
    mockMvc.perform(get("/api/v1/transactions")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT))
        .andExpect(status().isOk())
        .andExpect(
            result -> {
              boolean leaked =
                  objectMapper.readTree(result.getResponse().getContentAsString()).findValues("paymentId")
                      .stream()
                      .anyMatch(node -> node.asText().equals(paymentId));
              if (leaked) {
                throw new AssertionError("An unsubmitted payment must not expose a chain transaction");
              }
            });

    // Another tenant sees an empty list, never the merchant's evidence.
    mockMvc.perform(get("/api/v1/transactions")
            .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OTHER_MERCHANT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isArray());

    mockMvc.perform(get("/api/v1/transactions"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
  }

  @Test
  void listsMerchantScopedOperationEvidenceWithoutExposingSignedBytes() throws Exception {
    UUID paymentId = UUID.randomUUID();
    TransactionOperation operation =
        runtime.createOrGetOperation(
            TransactionOperation.create(
                "PAYMENT",
                paymentId,
                new MerchantId("demo-merchant"),
                TransactionOperationType.PAYMENT_ROUTER_CALL,
                new TransactionCall(
                    new ChainId(31_337),
                    EvmAddress.parse("0x1111111111111111111111111111111111111111"),
                    EvmAddress.parse("0x2222222222222222222222222222222222222222"),
                    BigInteger.ZERO,
                    "0x1234"),
                Instant.parse("2026-08-10T00:00:00Z")));

    mockMvc
        .perform(
            get("/api/v1/transactions/operations")
                .queryParam("paymentId", paymentId.toString())
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].operationId").value(operation.id().toString()))
        .andExpect(jsonPath("$[0].operationType").value("PAYMENT_ROUTER_CALL"))
        .andExpect(jsonPath("$[0].attempts").isArray())
        .andExpect(jsonPath("$[0].rawTransaction").doesNotExist());

    mockMvc
        .perform(
            get("/api/v1/transactions/operations")
                .queryParam("paymentId", paymentId.toString())
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OTHER_MERCHANT))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
  }
}
