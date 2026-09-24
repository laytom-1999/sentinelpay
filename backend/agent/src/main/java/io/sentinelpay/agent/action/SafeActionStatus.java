package io.sentinelpay.agent.action;

/** Approval and one-time execution lifecycle for the single supported asset-moving action. */
public enum SafeActionStatus {
  BUILDING,
  PENDING_APPROVAL,
  APPROVED,
  EXECUTING,
  EXECUTED,
  REJECTED,
  EXPIRED,
  FAILED
}
