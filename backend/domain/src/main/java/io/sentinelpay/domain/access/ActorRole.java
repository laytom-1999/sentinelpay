package io.sentinelpay.domain.access;

/** Roles are deliberately capability-oriented rather than UI-oriented. */
public enum ActorRole {
  MERCHANT_API,
  OPS_VIEWER,
  OPS_OPERATOR,
  APPROVER,
  ADMIN
}
