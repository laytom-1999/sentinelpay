package io.sentinelpay.payment;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Local process adapter used until the PostgreSQL ordering adapter is introduced. */
public final class InMemoryEventOrderTracker implements IdempotentEventConsumer.EventOrderTracker {
  private final ConcurrentHashMap<UUID, Instant> newestByAggregate = new ConcurrentHashMap<>();

  @Override
  public boolean isOutOfOrder(UUID aggregateId, Instant occurredAt) {
    Instant newest = newestByAggregate.get(aggregateId);
    return newest != null && occurredAt.isBefore(newest);
  }

  @Override
  public void observe(UUID aggregateId, Instant occurredAt) {
    newestByAggregate.merge(aggregateId, occurredAt, (existing, candidate) ->
        candidate.isAfter(existing) ? candidate : existing);
  }
}
