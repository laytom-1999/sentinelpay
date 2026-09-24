package io.sentinelpay.app.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "sentinelpay.approvals.expiry-scan-initial-delay-ms=600000",
      "sentinelpay.approvals.expiry-scan-delay-ms=600000",
      "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.sentinelpay.test"
    })
@AutoConfigureMockMvc
@ActiveProfiles("oauth2-jwt")
@Import(JwtResourceServerProfileTest.TestJwtConfiguration.class)
class JwtResourceServerProfileTest {
  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private JwtActorPrincipalConverter converter;

  @Test
  void mapsValidatedClaimsToTheExistingActorPrincipalContract() {
    var actor = converter.convert(jwt("merchant-token", "merchant-a", "MERCHANT_API"));

    assertEquals("merchant-subject", actor.actorId());
    assertEquals(ActorType.SERVICE_ACCOUNT, actor.actorType());
    assertEquals(java.util.Set.of(ActorRole.MERCHANT_API), actor.roles());
    assertEquals(java.util.Set.of("merchant-a"), actor.merchantScopes());
    assertEquals(AuthenticationMethod.OAUTH_JWT, actor.authenticationMethod());
  }

  @Test
  void authenticatesBusinessRequestsAndPreservesTenantAndRoleBoundaries() throws Exception {
    String response =
        mockMvc
            .perform(
                post("/api/v1/payments")
                    .header("Authorization", "Bearer merchant-token")
                    .header("Idempotency-Key", "jwt-profile-payment-key-0001")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(paymentJson()))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    String paymentId = objectMapper.readTree(response).path("id").asText();

    mockMvc
        .perform(
            get("/api/v1/payments/{paymentId}", paymentId)
                .header("Authorization", "Bearer other-merchant-token"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

    mockMvc
        .perform(
            post("/api/v1/payments")
                .header("Authorization", "Bearer viewer-token")
                .header("Idempotency-Key", "jwt-profile-payment-key-0002")
                .contentType(MediaType.APPLICATION_JSON)
                .content(paymentJson()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
  }

  @Test
  void rejectsMissingInvalidLocalAndMalformedClaimTokensWithStableErrors() throws Exception {
    mockMvc
        .perform(get("/api/v1/payments").header("X-Trace-Id", "jwt-missing-trace"))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
        .andExpect(jsonPath("$.traceId").isNotEmpty());

    for (String token :
        List.of("invalid-token", "sentinelpay-local-merchant-token-v1", "bad-claims-token")) {
      mockMvc
          .perform(get("/api/v1/payments").header("Authorization", "Bearer " + token))
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
  }

  @Test
  void rejectsUnknownRolesBeforeTheyReachApplicationServices() {
    IllegalArgumentException exception =
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class,
            () -> converter.convert(jwt("bad-claims-token", "merchant-a", "ROOT")));
    assertTrue(exception.getMessage().contains("role"));
  }

  private static String paymentJson() {
    return """
        {
          "chainId": 31337,
          "tokenAddress": "0x1111111111111111111111111111111111111111",
          "tokenDecimals": 6,
          "amountAtomic": "12500000",
          "recipient": "0x2222222222222222222222222222222222222222"
        }
        """;
  }

  private static Jwt jwt(String token, String merchantScope, String role) {
    String subject = role.equals("MERCHANT_API") ? "merchant-subject" : "viewer-subject";
    String actorType = role.equals("MERCHANT_API") ? "SERVICE_ACCOUNT" : "HUMAN_OPERATOR";
    return Jwt.withTokenValue(token)
        .header("alg", "test")
        .subject(subject)
        .issuer("https://issuer.sentinelpay.test")
        .audience(List.of("sentinelpay-api"))
        .issuedAt(Instant.parse("2026-08-14T00:00:00Z"))
        .expiresAt(Instant.parse("2099-08-14T01:00:00Z"))
        .claim("roles", List.of(role))
        .claim("merchant_scopes", List.of(merchantScope))
        .claim("actor_type", actorType)
        .build();
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class TestJwtConfiguration {
    @Bean
    JwtDecoder jwtDecoder() {
      return token ->
          switch (token) {
            case "merchant-token" -> jwt(token, "merchant-a", "MERCHANT_API");
            case "other-merchant-token" -> jwt(token, "merchant-b", "MERCHANT_API");
            case "viewer-token" -> jwt(token, "merchant-a", "OPS_VIEWER");
            case "bad-claims-token" -> jwt(token, "merchant-a", "ROOT");
            default -> throw new BadJwtException("Invalid test token");
          };
    }
  }
}
