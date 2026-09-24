package io.sentinelpay.domain.access;

/** The source of an actor identity, retained for audit evidence. */
public enum AuthenticationMethod {
  LOCAL_DEMO_BEARER,
  OAUTH_JWT,
  FUTURE_SERVICE_CREDENTIAL
}
