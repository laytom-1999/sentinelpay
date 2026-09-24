package io.sentinelpay.agent.knowledge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Local process adapter used until the pgvector persistence adapter is introduced. */
public final class InMemoryVectorStore implements VectorStore {
  private final List<Chunk> chunks = new ArrayList<>();

  @Override
  public synchronized void index(List<Chunk> newChunks) {
    chunks.addAll(newChunks);
  }

  @Override
  public synchronized void rebuild(List<Chunk> newChunks) {
    chunks.clear();
    chunks.addAll(newChunks);
  }

  @Override
  public synchronized List<ChunkMatch> search(double[] query, int limit, String merchantId) {
    if (limit <= 0) {
      throw new IllegalArgumentException("Search limit must be positive");
    }
    return chunks.stream()
        .filter(chunk -> chunk.merchantId() == null || chunk.merchantId().equals(merchantId))
        .map(chunk -> new ChunkMatch(chunk, cosine(query, chunk.embedding())))
        .sorted(Comparator.comparingDouble(ChunkMatch::score).reversed())
        .limit(limit)
        .toList();
  }

  @Override
  public synchronized int size() {
    return chunks.size();
  }

  private static double cosine(double[] left, double[] right) {
    if (left.length != right.length) {
      throw new IllegalArgumentException("Embedding dimensions must match for similarity search");
    }
    double dot = 0.0;
    for (int index = 0; index < left.length; index++) {
      dot += left[index] * right[index];
    }
    return dot;
  }
}
