package io.sentinelpay.app.access;

import io.sentinelpay.domain.access.ActorPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;

/** Request-bound principal accessor; controllers never parse identity headers directly. */
public final class RequestActorPrincipal {
  public static final String REQUEST_ATTRIBUTE = "sentinelpay.actorPrincipal";

  private RequestActorPrincipal() {}

  public static Optional<ActorPrincipal> find(HttpServletRequest request) {
    Object principal = request.getAttribute(REQUEST_ATTRIBUTE);
    return principal instanceof ActorPrincipal actor ? Optional.of(actor) : Optional.empty();
  }
}
