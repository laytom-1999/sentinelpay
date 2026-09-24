package io.sentinelpay.domain.access;

/** Intentionally non-specific so authorization failures do not reveal resource existence. */
public final class AccessDeniedException extends RuntimeException {
  public AccessDeniedException() {
    super("Resource not found or access is not allowed");
  }
}
