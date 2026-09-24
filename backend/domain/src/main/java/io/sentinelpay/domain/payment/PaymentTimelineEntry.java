package io.sentinelpay.domain.payment;

import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.event.PaymentTimelineEventType;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable append-only fact produced by the payment aggregate. */
public record PaymentTimelineEntry(
    UUID id,
    PaymentTimelineEventType type,
    PaymentStatus status,
    Instant occurredAt,
    ActorType actorType,
    String evidenceReference) {
  public PaymentTimelineEntry {
    Objects.requireNonNull(id, "timeline event ID must not be null");
    Objects.requireNonNull(type, "timeline event type must not be null");
    Objects.requireNonNull(status, "timeline status must not be null");
    Objects.requireNonNull(occurredAt, "timeline occurrence time must not be null");
    Objects.requireNonNull(actorType, "timeline actor type must not be null");
  }
}
