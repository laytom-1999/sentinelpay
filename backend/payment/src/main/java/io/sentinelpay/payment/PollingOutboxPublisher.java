package io.sentinelpay.payment;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

/**
 * Polls unpublished outbox rows and delivers them at least once. A failure releases the claim and
 * stops the batch so the same rows can be retried by a later poll or a restarted worker.
 */
public final class PollingOutboxPublisher {
  private final OutboxStore outbox;
  private final EventPublisher publisher;
  private final Clock clock;
  private final int batchSize;

  public PollingOutboxPublisher(OutboxStore outbox, EventPublisher publisher, Clock clock, int batchSize) {
    this.outbox = Objects.requireNonNull(outbox, "Outbox store must not be null");
    this.publisher = Objects.requireNonNull(publisher, "Event publisher must not be null");
    this.clock = Objects.requireNonNull(clock, "Clock must not be null");
    if (batchSize <= 0) {
      throw new IllegalArgumentException("Batch size must be positive");
    }
    this.batchSize = batchSize;
  }

  /** Publishes one claimed batch and returns how many records were durably marked published. */
  public int publishBatch() {
    List<OutboxRecord> claimed = outbox.claimUnpublished(batchSize);
    int published = 0;
    for (int index = 0; index < claimed.size(); index++) {
      OutboxRecord record = claimed.get(index);
      try {
        publisher.publish(record);
      } catch (RuntimeException exception) {
        for (int remaining = index; remaining < claimed.size(); remaining++) {
          outbox.releaseClaim(claimed.get(remaining).id());
        }
        break;
      }
      outbox.markPublished(record.id(), clock.instant());
      published++;
    }
    return published;
  }
}
