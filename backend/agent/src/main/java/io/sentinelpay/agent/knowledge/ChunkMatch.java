package io.sentinelpay.agent.knowledge;

import java.util.Objects;

/** One retrieval hit with its similarity score. */
public record ChunkMatch(Chunk chunk, double score) {
  public ChunkMatch {
    Objects.requireNonNull(chunk, "Chunk must not be null");
  }
}
