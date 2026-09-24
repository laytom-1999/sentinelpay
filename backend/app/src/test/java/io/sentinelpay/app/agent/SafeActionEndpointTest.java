package io.sentinelpay.app.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.sentinelpay.agent.action.InvalidSafeActionStateException;
import io.sentinelpay.agent.action.SafeActionNotFoundException;
import io.sentinelpay.app.access.RequestActorPrincipal;
import io.sentinelpay.app.api.ApiExceptionHandler;
import io.sentinelpay.app.observability.TraceIdFilter;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP contract proves the execution feature is off by default and preserves role separation. */
@SpringBootTest
@AutoConfigureMockMvc
class SafeActionEndpointTest {
  private static final String MERCHANT = "safe-action-api-merchant";
  private static final ActorPrincipal OPERATOR = actor("operator", ActorRole.OPS_OPERATOR);
  private static final ActorPrincipal MERCHANT_API = actor("merchant", ActorRole.MERCHANT_API);

  @Autowired private MockMvc mvc;
  @Autowired private ApiExceptionHandler exceptions;

  @Test
  void defaultOffAndUnauthorizedDraftsFailWithStableHttpSemantics() throws Exception {
    mvc.perform(
            post("/api/v1/safe-actions/erc20-transfers")
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPERATOR)
                .header("Idempotency-Key", "safe-action-http-key-0001")
                .contentType(MediaType.APPLICATION_JSON)
                .content(draftJson()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("SAFE_ACTION_DISABLED"));

    mvc.perform(
            post("/api/v1/safe-actions/erc20-transfers")
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, MERCHANT_API)
                .header("Idempotency-Key", "safe-action-http-key-0002")
                .contentType(MediaType.APPLICATION_JSON)
                .content(draftJson()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

    mvc.perform(
            post("/api/v1/safe-actions/erc20-transfers")
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPERATOR)
                .contentType(MediaType.APPLICATION_JSON)
                .content(draftJson()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

    mvc.perform(
            post("/api/v1/safe-actions/erc20-transfers")
                .requestAttr(RequestActorPrincipal.REQUEST_ATTRIBUTE, OPERATOR)
                .header("Idempotency-Key", "safe-action-http-key-0003")
                .contentType(MediaType.APPLICATION_JSON)
                .content(draftJson().replace("\n}", ",\n  \"calldata\": \"0xdeadbeef\"\n}")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

    var servletRequest = new MockHttpServletRequest();
    servletRequest.setAttribute(TraceIdFilter.REQUEST_ATTRIBUTE, "safe-action-http-trace");
    var invalidState =
        exceptions.handleInvalidSafeActionState(
            new InvalidSafeActionStateException("expired"), servletRequest);
    assertEquals(409, invalidState.getStatusCode().value());
    assertEquals("INVALID_SAFE_ACTION_STATE", invalidState.getBody().code());
    var notFound =
        exceptions.handleSafeActionNotFound(new SafeActionNotFoundException(), servletRequest);
    assertEquals(404, notFound.getStatusCode().value());
    assertEquals("RESOURCE_NOT_FOUND", notFound.getBody().code());
  }

  private static String draftJson() {
    return """
        {
          "chainId": 31337,
          "signerAddress": "0x1111111111111111111111111111111111111111",
          "tokenAddress": "0x2222222222222222222222222222222222222222",
          "recipient": "0x3333333333333333333333333333333333333333",
          "amountAtomic": "10"
        }
        """;
  }

  private static ActorPrincipal actor(String id, ActorRole role) {
    return new ActorPrincipal(
        id,
        role == ActorRole.MERCHANT_API ? ActorType.SERVICE_ACCOUNT : ActorType.HUMAN_OPERATOR,
        Set.of(role),
        Set.of(MERCHANT),
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }
}
