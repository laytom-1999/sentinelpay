package io.sentinelpay.agent.approval;

/**
 * The approved action vocabulary. Every entry is a controlled diagnostic or audit follow-up; none
 * signs, broadcasts, or moves an asset. Values outside this list are rejected at the tool layer.
 */
public enum ApprovalActionType {
  RETRY_RECEIPT_LOOKUP,
  OPEN_RECONCILIATION_CASE,
  BOUNDED_RESCAN
}
