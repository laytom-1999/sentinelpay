package io.sentinelpay.app.access;

import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.oauth2.jwt.Jwt;

/** Strictly maps validated JWT claims onto the existing tenant-aware application principal. */
final class JwtActorPrincipalConverter implements Converter<Jwt, ActorPrincipal> {
  private static final int MAX_VALUES = 32;
  private static final int MAX_VALUE_LENGTH = 128;

  @Override
  public ActorPrincipal convert(Jwt jwt) {
    Objects.requireNonNull(jwt, "JWT must not be null");
    String actorId = bounded(jwt.getSubject(), "subject");
    Set<ActorRole> roles = enumClaim(jwt, "roles", ActorRole.class);
    Set<String> merchantScopes = stringClaim(jwt, "merchant_scopes");
    ActorType actorType = enumValue(jwt.getClaimAsString("actor_type"), "actor_type", ActorType.class);
    if (merchantScopes.contains(ActorPrincipal.ALL_MERCHANTS_SCOPE)
        && !roles.contains(ActorRole.ADMIN)) {
      throw new IllegalArgumentException("Only ADMIN JWTs may use the all-merchants scope");
    }
    return new ActorPrincipal(
        actorId, actorType, roles, merchantScopes, AuthenticationMethod.OAUTH_JWT);
  }

  private static Set<String> stringClaim(Jwt jwt, String claimName) {
    Object claim = jwt.getClaims().get(claimName);
    if (!(claim instanceof Collection<?> values) || values.isEmpty() || values.size() > MAX_VALUES) {
      throw new IllegalArgumentException(
          "JWT claim " + claimName + " must be a non-empty bounded array");
    }
    LinkedHashSet<String> result = new LinkedHashSet<>();
    for (Object value : values) {
      if (!(value instanceof String text)) {
        throw new IllegalArgumentException("JWT claim " + claimName + " must contain strings");
      }
      result.add(bounded(text, claimName));
    }
    return Set.copyOf(result);
  }

  private static <E extends Enum<E>> Set<E> enumClaim(
      Jwt jwt, String claimName, Class<E> enumType) {
    LinkedHashSet<E> result = new LinkedHashSet<>();
    for (String value : stringClaim(jwt, claimName)) {
      result.add(enumValue(value, claimName, enumType));
    }
    return Set.copyOf(result);
  }

  private static <E extends Enum<E>> E enumValue(
      String value, String claimName, Class<E> enumType) {
    String bounded = bounded(value, claimName);
    try {
      return Enum.valueOf(enumType, bounded);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException(
          "JWT claim " + claimName + " contains an unsupported value", exception);
    }
  }

  private static String bounded(String value, String claimName) {
    if (value == null || value.isBlank() || value.length() > MAX_VALUE_LENGTH) {
      throw new IllegalArgumentException("JWT claim " + claimName + " is missing or invalid");
    }
    return value;
  }
}
