package io.sentinelpay.domain.event;

import java.util.Objects;
import java.util.UUID;

/** Identifies the aggregate whose lifecycle produced an event. */
public record AggregateReference(String type, UUID id) {
  public AggregateReference {
    Objects.requireNonNull(type, "type must not be null");
    Objects.requireNonNull(id, "id must not be null");
    if (type.isBlank()) {
      throw new IllegalArgumentException("Aggregate type must not be blank");
    }
  }
}
