package io.sentinelpay.payment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Local process adapter used until the PostgreSQL outbox adapter is introduced. */
public final class InMemoryOutboxStore implements OutboxStore {
  private final List<OutboxRecord> records = new ArrayList<>();
  private final Set<UUID> claimed = new HashSet<>();

  @Override
  public synchronized void append(OutboxRecord record) {
    records.add(record);
  }

  @Override
  public synchronized List<OutboxRecord> claimUnpublished(int limit) {
    if (limit <= 0) {
      throw new IllegalArgumentException("Claim limit must be positive");
    }
    List<OutboxRecord> batch =
        records.stream()
            .filter(record -> !record.published())
            .filter(record -> !claimed.contains(record.id()))
            .sorted(Comparator.comparing(OutboxRecord::createdAt).thenComparing(OutboxRecord::id))
            .limit(limit)
            .toList();
    batch.forEach(record -> claimed.add(record.id()));
    return batch;
  }

  @Override
  public synchronized void markPublished(UUID recordId, Instant publishedAt) {
    for (int index = 0; index < records.size(); index++) {
      OutboxRecord record = records.get(index);
      if (record.id().equals(recordId)) {
        records.set(index, record.markPublished(publishedAt));
        claimed.remove(recordId);
        return;
      }
    }
    throw new IllegalStateException("Cannot publish an unknown outbox record: " + recordId);
  }

  @Override
  public synchronized void releaseClaim(UUID recordId) {
    claimed.remove(recordId);
  }

  @Override
  public synchronized long unpublishedCount() {
    return records.stream().filter(record -> !record.published()).count();
  }

  public synchronized List<OutboxRecord> snapshot() {
    return List.copyOf(records);
  }
}
