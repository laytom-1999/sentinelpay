package io.sentinelpay.agent.knowledge;

import java.util.Locale;

/**
 * Deterministic offline embedding: hashed lexical features with L2 normalization. It keeps retrieval
 * testable without external models; a real generator can be swapped in behind {@link EmbeddingModel}.
 */
public final class HashingEmbeddingModel implements EmbeddingModel {
  private final int dimensions;

  public HashingEmbeddingModel(int dimensions) {
    if (dimensions <= 0) {
      throw new IllegalArgumentException("Embedding dimensions must be positive");
    }
    this.dimensions = dimensions;
  }

  @Override
  public double[] embed(String text) {
    double[] vector = new double[dimensions];
    String normalized = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ");
    for (String token : normalized.split("\\s+")) {
      if (token.isBlank()) {
        continue;
      }
      int hash = token.hashCode();
      int index = Math.floorMod(hash, dimensions);
      vector[index] += (hash & Integer.MIN_VALUE) == 0 ? 1.0 : -1.0;
    }
    double norm = 0.0;
    for (double value : vector) {
      norm += value * value;
    }
    if (norm > 0.0) {
      double scale = Math.sqrt(norm);
      for (int index = 0; index < vector.length; index++) {
        vector[index] /= scale;
      }
    }
    return vector;
  }

  @Override
  public int dimensions() {
    return dimensions;
  }
}
