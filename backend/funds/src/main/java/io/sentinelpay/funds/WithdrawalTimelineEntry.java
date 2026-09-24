package io.sentinelpay.funds;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Append-only business lifecycle evidence; transaction attempts remain in the shared runtime. */
public record WithdrawalTimelineEntry(
    UUID id, WithdrawalStatus status, Instant occurredAt, String evidence) {
  public WithdrawalTimelineEntry {
    Objects.requireNonNull(id, "Timeline entry ID must not be null");
    Objects.requireNonNull(status, "Withdrawal status must not be null");
    Objects.requireNonNull(occurredAt, "Timeline occurrence time must not be null");
    Objects.requireNonNull(evidence, "Timeline evidence must not be null");
    if (evidence.isBlank() || evidence.length() > 512) {
      throw new IllegalArgumentException("Timeline evidence must be 1 to 512 characters");
    }
  }
}
