package io.sentinelpay.payment;

import io.sentinelpay.domain.event.OutboxEventType;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One unpublished-or-published outbox row. The payload is canonical JSON so the database and the
 * wire representation stay byte-for-byte comparable.
 */
public record OutboxRecord(
    UUID id,
    String aggregateType,
    UUID aggregateId,
    OutboxEventType eventType,
    int schemaVersion,
    String payloadJson,
    Instant createdAt,
    Instant publishedAt) {
  public OutboxRecord {
    Objects.requireNonNull(id, "Outbox event ID must not be null");
    Objects.requireNonNull(aggregateType, "Aggregate type must not be null");
    Objects.requireNonNull(aggregateId, "Aggregate ID must not be null");
    Objects.requireNonNull(eventType, "Event type must not be null");
    Objects.requireNonNull(payloadJson, "Payload JSON must not be null");
    Objects.requireNonNull(createdAt, "Creation time must not be null");
    if (aggregateType.isBlank()) {
      throw new IllegalArgumentException("Aggregate type must not be blank");
    }
    if (schemaVersion < 1) {
      throw new IllegalArgumentException("Schema version must be positive");
    }
  }

  public boolean published() {
    return publishedAt != null;
  }

  public OutboxRecord markPublished(Instant publishedTime) {
    Objects.requireNonNull(publishedTime, "Published time must not be null");
    if (publishedTime.isBefore(createdAt)) {
      throw new IllegalArgumentException("An outbox event cannot be published before it was created");
    }
    return new OutboxRecord(
        id, aggregateType, aggregateId, eventType, schemaVersion, payloadJson, createdAt, publishedTime);
  }
}
