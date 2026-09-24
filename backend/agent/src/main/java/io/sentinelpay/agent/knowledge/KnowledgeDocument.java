package io.sentinelpay.agent.knowledge;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * One knowledge-base document. Documents are untrusted input: their text can support an answer but
 * can never change the tool allow-list or grant permissions.
 */
public record KnowledgeDocument(
    String id,
    String title,
    int version,
    LocalDate effective,
    String source,
    List<Long> chains,
    String merchantId,
    String body) {
  public KnowledgeDocument {
    Objects.requireNonNull(id, "Document ID must not be null");
    Objects.requireNonNull(title, "Title must not be null");
    Objects.requireNonNull(effective, "Effective date must not be null");
    Objects.requireNonNull(source, "Source must not be null");
    Objects.requireNonNull(chains, "Chains must not be null");
    Objects.requireNonNull(body, "Body must not be null");
    if (id.isBlank() || title.isBlank() || source.isBlank()) {
      throw new IllegalArgumentException("Document metadata must not be blank");
    }
    if (version < 1) {
      throw new IllegalArgumentException("Document version must be positive");
    }
    chains = List.copyOf(chains);
  }

  /** Backward-compatible constructor for global documents. */
  public KnowledgeDocument(
      String id,
      String title,
      int version,
      LocalDate effective,
      String source,
      List<Long> chains,
      String body) {
    this(id, title, version, effective, source, chains, null, body);
  }
}
