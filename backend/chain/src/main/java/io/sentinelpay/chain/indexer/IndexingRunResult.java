package io.sentinelpay.chain.indexer;

import java.util.Objects;
import java.util.Optional;

/** Summary suitable for metrics/audit and an explicit reorg-rescan hand-off. */
public record IndexingRunResult(
    Optional<BlockRange> scannedRange,
    int newEvents,
    int duplicateEvents,
    Optional<ReorgResolution> reorg) {
  public IndexingRunResult {
    scannedRange = Objects.requireNonNull(scannedRange, "Scanned range must not be null");
    reorg = Objects.requireNonNull(reorg, "Reorg result must not be null");
    if (newEvents < 0 || duplicateEvents < 0) {
      throw new IllegalArgumentException("Event counters must not be negative");
    }
  }

  public static IndexingRunResult idle() {
    return new IndexingRunResult(Optional.empty(), 0, 0, Optional.empty());
  }

  public boolean rescanRequired() {
    return reorg.isPresent();
  }
}
