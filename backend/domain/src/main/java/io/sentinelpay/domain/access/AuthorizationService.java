package io.sentinelpay.domain.access;

/** Port invoked by payment, reconciliation, and AI-tool application services. */
public interface AuthorizationService {
  void authorize(ActorPrincipal actor, String merchantId, AccessAction action);
}
