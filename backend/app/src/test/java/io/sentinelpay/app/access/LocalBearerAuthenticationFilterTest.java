package io.sentinelpay.app.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.observability.TraceIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LocalBearerAuthenticationFilterTest {
  private final LocalBearerAuthenticationFilter filter =
      new LocalBearerAuthenticationFilter(
          new LocalDemoIdentityRegistry(), new ObjectMapper().findAndRegisterModules());

  @Test
  void rejectsMissingCredentialWithAStableUnauthenticatedResponse() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/payments");
    request.setAttribute(TraceIdFilter.REQUEST_ATTRIBUTE, "trace-test-0001");
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    assertEquals(401, response.getStatus());
    assertTrue(response.getContentAsString().contains("UNAUTHENTICATED"));
    assertTrue(response.getContentAsString().contains("trace-test-0001"));
  }

  @Test
  void attachesTheAuthenticatedPrincipalForDownstreamApplicationServices() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/payments");
    request.addHeader("Authorization", "Bearer sentinelpay-local-merchant-token-v1");
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    var principal = RequestActorPrincipal.find(request);
    assertTrue(principal.isPresent());
    assertNotNull(principal.orElseThrow());
    assertEquals("demo-merchant-api", principal.orElseThrow().actorId());
  }
}
