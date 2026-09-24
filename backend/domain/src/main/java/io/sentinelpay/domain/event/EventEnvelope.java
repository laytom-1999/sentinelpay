package io.sentinelpay.domain.event;

import java.time.Instant;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Versioned, tenant-scoped event metadata. Payloads are forbidden from carrying credentials or
 * unredacted prompts.
 */
public record EventEnvelope(
    UUID eventId,
    String eventType,
    int schemaVersion,
    Instant occurredAt,
    AggregateReference aggregate,
    String merchantId,
    String traceId,
    Map<String, Object> payload) {
  private static final Set<String> FORBIDDEN_PAYLOAD_FIELDS =
      Set.of("privatekey", "accesstoken", "authorization", "prompt", "credential");

  public EventEnvelope {
    Objects.requireNonNull(eventId, "eventId must not be null");
    Objects.requireNonNull(eventType, "eventType must not be null");
    Objects.requireNonNull(occurredAt, "occurredAt must not be null");
    Objects.requireNonNull(aggregate, "aggregate must not be null");
    Objects.requireNonNull(merchantId, "merchantId must not be null");
    Objects.requireNonNull(traceId, "traceId must not be null");
    Objects.requireNonNull(payload, "payload must not be null");
    if (eventType.isBlank() || merchantId.isBlank() || traceId.isBlank() || schemaVersion < 1) {
      throw new IllegalArgumentException("Event metadata must be non-blank and schema version positive");
    }
    payload = Map.copyOf(payload);
    assertSafePayload(payload);
  }

  @SuppressWarnings("unchecked")
  private static void assertSafePayload(Object value) {
    if (value instanceof Map<?, ?> map) {
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        if (FORBIDDEN_PAYLOAD_FIELDS.contains(key)) {
          throw new IllegalArgumentException("Event payload must not contain sensitive field: " + entry.getKey());
        }
        assertSafePayload(entry.getValue());
      }
    } else if (value instanceof Collection<?> collection) {
      for (Object item : collection) {
        assertSafePayload(item);
      }
    }
  }
}
