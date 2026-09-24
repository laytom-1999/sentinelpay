package io.sentinelpay.domain.access;

import java.util.Objects;
import java.util.Set;

/** Immutable authenticated identity used by all application services and AI tools. */
public record ActorPrincipal(
    String actorId,
    ActorType actorType,
    Set<ActorRole> roles,
    Set<String> merchantScopes,
    AuthenticationMethod authenticationMethod) {
  public static final String ALL_MERCHANTS_SCOPE = "*";

  public ActorPrincipal {
    Objects.requireNonNull(actorId, "actorId must not be null");
    Objects.requireNonNull(actorType, "actorType must not be null");
    Objects.requireNonNull(roles, "roles must not be null");
    Objects.requireNonNull(merchantScopes, "merchantScopes must not be null");
    Objects.requireNonNull(authenticationMethod, "authenticationMethod must not be null");
    if (actorId.isBlank() || roles.isEmpty() || merchantScopes.isEmpty()) {
      throw new IllegalArgumentException("Actor principal must have an ID, role, and merchant scope");
    }
    if (merchantScopes.stream().anyMatch(scope -> scope == null || scope.isBlank())) {
      throw new IllegalArgumentException("Merchant scopes must not contain blank values");
    }
    roles = Set.copyOf(roles);
    merchantScopes = Set.copyOf(merchantScopes);
  }

  public boolean hasRole(ActorRole role) {
    return roles.contains(role);
  }

  public boolean hasMerchantScope(String merchantId) {
    return merchantScopes.contains(ALL_MERCHANTS_SCOPE) || merchantScopes.contains(merchantId);
  }
}
