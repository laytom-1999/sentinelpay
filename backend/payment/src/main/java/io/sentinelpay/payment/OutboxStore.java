package io.sentinelpay.payment;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Outbox persistence port. Appends share the business write transaction; publishing is a separate
 * at-least-once step that never decides payment truth.
 */
public interface OutboxStore {
  void append(OutboxRecord record);

  /** Atomically claims up to {@code limit} unpublished records in creation order. */
  List<OutboxRecord> claimUnpublished(int limit);

  void markPublished(UUID recordId, Instant publishedAt);

  /** Returns a failed claim to the unpublished pool so a later poll can retry it. */
  void releaseClaim(UUID recordId);

  long unpublishedCount();
}
