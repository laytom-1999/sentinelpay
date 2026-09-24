package io.sentinelpay.payment;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Local process adapter used until the PostgreSQL processed-event adapter is introduced. */
public final class InMemoryProcessedEventStore implements ProcessedEventStore {
  private final ConcurrentHashMap<UUID, String> outcomes = new ConcurrentHashMap<>();
  private final AtomicLong duplicates = new AtomicLong();

  @Override
  public Optional<String> outcomeFor(UUID eventId) {
    return Optional.ofNullable(outcomes.get(eventId));
  }

  @Override
  public boolean claim(UUID eventId) {
    Objects.requireNonNull(eventId, "Event ID must not be null");
    return outcomes.putIfAbsent(eventId, "PROCESSING") == null;
  }

  @Override
  public void complete(UUID eventId, String outcome) {
    Objects.requireNonNull(eventId, "Event ID must not be null");
    Objects.requireNonNull(outcome, "Outcome must not be null");
    if (!outcomes.replace(eventId, "PROCESSING", outcome)) {
      throw new IllegalStateException("Processed event was not claimed: " + eventId);
    }
  }

  @Override
  public void release(UUID eventId) {
    outcomes.remove(eventId, "PROCESSING");
  }

  @Override
  public void recordDuplicate(UUID eventId) {
    Objects.requireNonNull(eventId, "Event ID must not be null");
    duplicates.incrementAndGet();
  }

  @Override
  public long countByOutcome(String outcome) {
    if ("DUPLICATE_SKIPPED".equals(outcome)) {
      return duplicates.get();
    }
    return outcomes.values().stream().filter(value -> value.equals(outcome)).count();
  }
}
