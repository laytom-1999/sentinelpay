package io.sentinelpay.funds;

/** A prepared safe action cannot be routed through the ordinary withdrawal submission endpoint. */
public final class SafeActionApprovalRequiredException extends IllegalStateException {
  public SafeActionApprovalRequiredException() {
    super("SAFE_ACTION_APPROVAL_REQUIRED");
  }
}
