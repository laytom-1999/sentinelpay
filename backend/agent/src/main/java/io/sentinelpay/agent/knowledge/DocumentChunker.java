package io.sentinelpay.agent.knowledge;

import java.util.ArrayList;
import java.util.List;

/** Splits document bodies into paragraph-level chunks capped by a character budget. */
public final class DocumentChunker {
  private final int maxChunkChars;

  public DocumentChunker(int maxChunkChars) {
    if (maxChunkChars <= 0) {
      throw new IllegalArgumentException("Chunk character budget must be positive");
    }
    this.maxChunkChars = maxChunkChars;
  }

  public List<Chunk> chunk(KnowledgeDocument document, EmbeddingModel embeddings) {
    List<Chunk> chunks = new ArrayList<>();
    int sequence = 0;
    for (String section : splitSections(document.body())) {
      for (String piece : cap(section)) {
        chunks.add(
            new Chunk(
                document.id() + "-" + sequence,
                document.id(),
                document.source(),
                document.merchantId(),
                piece,
                embeddings.embed(document.title() + "\n" + piece)));
        sequence++;
      }
    }
    if (chunks.isEmpty()) {
      throw new IllegalArgumentException("Knowledge document " + document.id() + " produced no chunks");
    }
    return List.copyOf(chunks);
  }

  private static List<String> splitSections(String body) {
    List<String> sections = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (String line : body.split("\n")) {
      if (line.startsWith("#") && !current.isEmpty()) {
        sections.add(current.toString().strip());
        current.setLength(0);
      }
      current.append(line).append('\n');
    }
    if (!current.isEmpty()) {
      sections.add(current.toString().strip());
    }
    sections.removeIf(String::isBlank);
    return sections;
  }

  private List<String> cap(String section) {
    if (section.length() <= maxChunkChars) {
      return List.of(section);
    }
    List<String> pieces = new ArrayList<>();
    for (int start = 0; start < section.length(); start += maxChunkChars) {
      pieces.add(section.substring(start, Math.min(section.length(), start + maxChunkChars)).strip());
    }
    pieces.removeIf(String::isBlank);
    return List.copyOf(pieces);
  }
}
