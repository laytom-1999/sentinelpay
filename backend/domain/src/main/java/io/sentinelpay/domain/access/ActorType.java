package io.sentinelpay.domain.access;

/** The kind of authenticated subject that initiated an action. */
public enum ActorType {
  SERVICE_ACCOUNT,
  HUMAN_OPERATOR,
  LOCAL_DEMO_ADMIN
}
