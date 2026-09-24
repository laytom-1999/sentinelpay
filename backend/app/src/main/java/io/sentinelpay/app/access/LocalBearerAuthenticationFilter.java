package io.sentinelpay.app.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.api.ApiError;
import io.sentinelpay.app.observability.TraceIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Deterministic local-profile bearer authentication; oauth2-jwt uses Resource Server instead. */
@Component
@Profile("local")
@Order(Ordered.LOWEST_PRECEDENCE)
public final class LocalBearerAuthenticationFilter extends OncePerRequestFilter {
  private static final String AUTHORIZATION_HEADER = "Authorization";
  private static final String BEARER_PREFIX = "Bearer ";

  private final LocalDemoIdentityRegistry identities;
  private final ObjectMapper objectMapper;

  public LocalBearerAuthenticationFilter(LocalDemoIdentityRegistry identities, ObjectMapper objectMapper) {
    this.identities = identities;
    this.objectMapper = objectMapper;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return request.getRequestURI().startsWith("/actuator/") || "OPTIONS".equalsIgnoreCase(request.getMethod());
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String bearerToken = bearerToken(request.getHeader(AUTHORIZATION_HEADER));
    var principal = identities.authenticate(bearerToken);
    if (principal.isEmpty()) {
      writeUnauthenticated(response, request);
      return;
    }

    request.setAttribute(RequestActorPrincipal.REQUEST_ATTRIBUTE, principal.get());
    filterChain.doFilter(request, response);
  }

  private String bearerToken(String header) {
    if (header == null || !header.startsWith(BEARER_PREFIX) || header.length() == BEARER_PREFIX.length()) {
      return "";
    }
    return header.substring(BEARER_PREFIX.length());
  }

  private void writeUnauthenticated(HttpServletResponse response, HttpServletRequest request)
      throws IOException {
    String traceId =
        Objects.toString(request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE), "unknown");
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    objectMapper.writeValue(
        response.getWriter(),
        new ApiError("UNAUTHENTICATED", "Authentication is required.", traceId, Instant.now()));
  }
}
