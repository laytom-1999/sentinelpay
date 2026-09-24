package io.sentinelpay.agent.knowledge;

import java.util.Objects;

/** One indexed slice of a knowledge document. */
public record Chunk(
    String id, String documentId, String source, String merchantId, String text, double[] embedding) {
  public Chunk {
    Objects.requireNonNull(id, "Chunk ID must not be null");
    Objects.requireNonNull(documentId, "Document ID must not be null");
    Objects.requireNonNull(source, "Chunk source must not be null");
    Objects.requireNonNull(text, "Chunk text must not be null");
    Objects.requireNonNull(embedding, "Embedding must not be null");
    if (text.isBlank()) {
      throw new IllegalArgumentException("Chunk text must not be blank");
    }
    embedding = embedding.clone();
  }

  /** Backward-compatible constructor for global chunks without a source label. */
  public Chunk(String id, String documentId, String text, double[] embedding) {
    this(id, documentId, documentId, null, text, embedding);
  }
}
