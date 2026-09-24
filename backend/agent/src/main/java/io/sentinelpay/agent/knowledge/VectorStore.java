package io.sentinelpay.agent.knowledge;

import java.util.List;

/** Vector store port. The MVP target is pgvector; this offline adapter keeps the contract stable. */
public interface VectorStore {
  void index(List<Chunk> chunks);

  /** Drops all existing chunks and indexes the provided ones atomically from the caller's view. */
  void rebuild(List<Chunk> chunks);

  List<ChunkMatch> search(double[] query, int limit, String merchantId);

  default List<ChunkMatch> search(double[] query, int limit) {
    return search(query, limit, null);
  }

  int size();
}
