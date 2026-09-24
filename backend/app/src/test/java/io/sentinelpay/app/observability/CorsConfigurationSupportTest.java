package io.sentinelpay.app.observability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;

class CorsConfigurationSupportTest {
  private static final String CONSOLE_ORIGIN = "http://localhost:3001";

  private final CorsFilter filter = new CorsConfigurationSupport().apiCorsFilter().getFilter();

  @Test
  void allowsTheDocumentedLocalConsoleOriginForPaymentApis() throws Exception {
    MockHttpServletResponse response = preflight("/api/v1/payments", CONSOLE_ORIGIN);

    assertEquals(200, response.getStatus());
    assertEquals(CONSOLE_ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
    assertEquals("GET,POST,OPTIONS", response.getHeader("Access-Control-Allow-Methods"));
  }

  @Test
  void rejectsAnUntrustedOriginForPaymentApis() throws Exception {
    MockHttpServletResponse response = preflight("/api/v1/payments", "https://untrusted.example");

    assertEquals(403, response.getStatus());
    assertNull(response.getHeader("Access-Control-Allow-Origin"));
  }

  @Test
  void actuatorEndpointsRemainOutsideTheCorsMapping() throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
    request.addHeader("Origin", CONSOLE_ORIGIN);
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());

    assertEquals(200, response.getStatus());
    assertNull(response.getHeader("Access-Control-Allow-Origin"));
  }

  private MockHttpServletResponse preflight(String path, String origin)
      throws ServletException, IOException {
    MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", path);
    request.addHeader("Origin", origin);
    request.addHeader("Access-Control-Request-Method", "GET");
    MockHttpServletResponse response = new MockHttpServletResponse();

    filter.doFilter(request, response, new MockFilterChain());
    return response;
  }
}
