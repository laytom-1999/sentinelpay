package io.sentinelpay.chain.indexer;

import java.util.Objects;
import java.util.Optional;

/** Outcome of observing one header; callers must schedule the supplied rescan before indexing more logs. */
public record BlockObservation(BlockHeader head, Optional<ReorgResolution> reorg) {
  public BlockObservation {
    Objects.requireNonNull(head, "Observed header must not be null");
    reorg = Objects.requireNonNull(reorg, "Reorg result must not be null");
  }

  public static BlockObservation canonical(BlockHeader header) {
    return new BlockObservation(header, Optional.empty());
  }

  public static BlockObservation reorg(BlockHeader header, ReorgResolution resolution) {
    return new BlockObservation(header, Optional.of(resolution));
  }
}
