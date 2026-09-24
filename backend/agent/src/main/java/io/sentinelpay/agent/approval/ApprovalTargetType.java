package io.sentinelpay.agent.approval;

/** Targets an approval can reference. Both are existing SentinelPay resources, never raw addresses. */
public enum ApprovalTargetType {
  PAYMENT,
  CASE
}
