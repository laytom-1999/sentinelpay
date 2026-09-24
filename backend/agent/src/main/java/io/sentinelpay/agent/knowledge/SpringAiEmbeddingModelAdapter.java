package io.sentinelpay.agent.knowledge;

import java.util.Objects;

/** Bridges the Spring AI embedding abstraction to the deterministic knowledge-base port. */
public final class SpringAiEmbeddingModelAdapter implements EmbeddingModel {
  private final org.springframework.ai.embedding.EmbeddingModel delegate;
  private final int expectedDimensions;

  public SpringAiEmbeddingModelAdapter(
      org.springframework.ai.embedding.EmbeddingModel delegate, int expectedDimensions) {
    this.delegate = Objects.requireNonNull(delegate, "Spring AI embedding model must not be null");
    if (expectedDimensions <= 0) {
      throw new IllegalArgumentException("Expected embedding dimensions must be positive");
    }
    this.expectedDimensions = expectedDimensions;
  }

  @Override
  public double[] embed(String text) {
    float[] result = delegate.embed(text);
    if (result.length != expectedDimensions) {
      throw new IllegalStateException(
          "Embedding dimension mismatch: expected "
              + expectedDimensions
              + " but provider returned "
              + result.length);
    }
    double[] converted = new double[result.length];
    for (int index = 0; index < result.length; index++) {
      converted[index] = result[index];
    }
    return converted;
  }

  @Override
  public int dimensions() {
    return expectedDimensions;
  }
}
