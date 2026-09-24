package io.sentinelpay.agent.knowledge;

import java.util.List;
import java.util.Objects;

/**
 * Retrieval facade over the knowledge base. Retrieved text is evidence for answers only; it never
 * influences the tool allow-list or authorization decisions.
 */
public final class KnowledgeBase {
  private final VectorStore vectorStore;
  private final EmbeddingModel embeddings;
  private final DocumentChunker chunker;

  public KnowledgeBase(VectorStore vectorStore, EmbeddingModel embeddings, DocumentChunker chunker) {
    this.vectorStore = Objects.requireNonNull(vectorStore, "Vector store must not be null");
    this.embeddings = Objects.requireNonNull(embeddings, "Embedding model must not be null");
    this.chunker = Objects.requireNonNull(chunker, "Chunker must not be null");
  }

  public void ingest(KnowledgeDocument document) {
    Objects.requireNonNull(document, "Document must not be null");
    vectorStore.index(chunker.chunk(document, embeddings));
  }

  /** Rebuilds the whole index; used by the ingestion command instead of partial updates. */
  public void rebuild(List<KnowledgeDocument> documents) {
    Objects.requireNonNull(documents, "Documents must not be null");
    List<Chunk> chunks =
        documents.stream().flatMap(document -> chunker.chunk(document, embeddings).stream()).toList();
    vectorStore.rebuild(chunks);
  }

  public List<ChunkMatch> search(String query, int limit) {
    return search(query, limit, null);
  }

  /** Returns global evidence plus evidence belonging to the authenticated merchant. */
  public List<ChunkMatch> search(String query, int limit, String merchantId) {
    Objects.requireNonNull(query, "Query must not be null");
    if (query.isBlank()) {
      return List.of();
    }
    return vectorStore.search(embeddings.embed(query), limit, merchantId);
  }

  public int indexedChunks() {
    return vectorStore.size();
  }
}
