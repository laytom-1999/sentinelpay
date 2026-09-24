package io.sentinelpay.agent.knowledge;

/** Vector generation is isolated behind this port; pgvector or an external model can replace it. */
public interface EmbeddingModel {
  double[] embed(String text);

  int dimensions();
}
