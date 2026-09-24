package io.sentinelpay.app.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.app.api.ApiError;
import io.sentinelpay.app.observability.TraceIdFilter;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

/** Keeps existing local/default behavior while adding one explicit standard JWT profile. */
@Configuration
@EnableWebSecurity
class ApiSecurityConfiguration {
  @Bean
  @Profile("!oauth2-jwt")
  SecurityFilterChain nonJwtSecurityFilterChain(HttpSecurity http) throws Exception {
    http.csrf(csrf -> csrf.disable())
        .cors(Customizer.withDefaults())
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
    return http.build();
  }

  @Bean
  @Profile("oauth2-jwt")
  JwtActorPrincipalConverter jwtActorPrincipalConverter() {
    return new JwtActorPrincipalConverter();
  }

  @Bean
  @Profile("oauth2-jwt")
  AuthenticationEntryPoint apiAuthenticationEntryPoint(ObjectMapper objectMapper) {
    return (request, response, exception) -> {
      String traceId =
          Objects.toString(request.getAttribute(TraceIdFilter.REQUEST_ATTRIBUTE), "unknown");
      response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
      response.setContentType(MediaType.APPLICATION_JSON_VALUE);
      objectMapper.writeValue(
          response.getWriter(),
          new ApiError(
              "UNAUTHENTICATED", "Authentication is required.", traceId, Instant.now()));
    };
  }

  @Bean
  @Profile("oauth2-jwt")
  SecurityFilterChain jwtSecurityFilterChain(
      HttpSecurity http,
      Environment environment,
      TraceIdFilter traceIdFilter,
      JwtActorPrincipalConverter converter,
      AuthenticationEntryPoint apiAuthenticationEntryPoint)
      throws Exception {
    if (Arrays.asList(environment.getActiveProfiles()).contains("local")) {
      throw new IllegalStateException(
          "The oauth2-jwt and local authentication profiles cannot be active together");
    }
    JwtActorPrincipalRequestFilter principalFilter =
        new JwtActorPrincipalRequestFilter(converter, apiAuthenticationEntryPoint);
    http.csrf(csrf -> csrf.disable())
        .cors(Customizer.withDefaults())
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .requestCache(cache -> cache.disable())
        .authorizeHttpRequests(
            authorize ->
                authorize
                    .requestMatchers(HttpMethod.OPTIONS, "/**")
                    .permitAll()
                    .requestMatchers("/actuator/**")
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        .exceptionHandling(errors -> errors.authenticationEntryPoint(apiAuthenticationEntryPoint))
        .oauth2ResourceServer(
            oauth ->
                oauth
                    .jwt(Customizer.withDefaults())
                    .authenticationEntryPoint(apiAuthenticationEntryPoint))
        .addFilterBefore(traceIdFilter, BearerTokenAuthenticationFilter.class)
        .addFilterAfter(principalFilter, BearerTokenAuthenticationFilter.class);
    return http.build();
  }
}
