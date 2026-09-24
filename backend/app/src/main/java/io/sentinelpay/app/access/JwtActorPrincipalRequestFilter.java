package io.sentinelpay.app.access;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bridges Spring Security's verified Jwt into the request attribute consumed by application APIs. */
final class JwtActorPrincipalRequestFilter extends OncePerRequestFilter {
  private final JwtActorPrincipalConverter converter;
  private final AuthenticationEntryPoint authenticationEntryPoint;

  JwtActorPrincipalRequestFilter(
      JwtActorPrincipalConverter converter, AuthenticationEntryPoint authenticationEntryPoint) {
    this.converter = converter;
    this.authenticationEntryPoint = authenticationEntryPoint;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
      try {
        request.setAttribute(
            RequestActorPrincipal.REQUEST_ATTRIBUTE,
            converter.convert(jwtAuthentication.getToken()));
      } catch (IllegalArgumentException exception) {
        SecurityContextHolder.clearContext();
        authenticationEntryPoint.commence(
            request,
            response,
            new BadCredentialsException("JWT identity claims are invalid", exception));
        return;
      }
    }
    filterChain.doFilter(request, response);
  }
}
