package io.sentinelpay.agent.knowledge;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Parses the minimal YAML front matter contract (title, version, effective, source, chains) from a
 * Markdown knowledge document. Anything beyond the front matter is treated as untrusted body text.
 */
public final class KnowledgeDocumentLoader {
  private static final String FENCE = "---";

  public KnowledgeDocument parse(String id, String markdown) {
    List<String> lines = markdown.lines().toList();
    if (lines.isEmpty() || !FENCE.equals(lines.getFirst().trim())) {
      throw new IllegalArgumentException("Knowledge document " + id + " must start with front matter");
    }
    int closing = -1;
    for (int index = 1; index < lines.size(); index++) {
      if (FENCE.equals(lines.get(index).trim())) {
        closing = index;
        break;
      }
    }
    if (closing < 0) {
      throw new IllegalArgumentException("Knowledge document " + id + " has unterminated front matter");
    }
    String title = null;
    int version = 0;
    LocalDate effective = null;
    String source = null;
    String merchantId = null;
    List<Long> chains = List.of();
    for (String line : lines.subList(1, closing)) {
      int separator = line.indexOf(':');
      if (separator <= 0) {
        continue;
      }
      String key = line.substring(0, separator).trim();
      String value = line.substring(separator + 1).trim();
      switch (key) {
        case "title" -> title = value;
        case "version" -> version = Integer.parseInt(value);
        case "effective" -> effective = LocalDate.parse(value);
        case "source" -> source = value;
        case "merchant" -> merchantId = value.isBlank() || "global".equals(value) ? null : value;
        case "chains" -> chains = parseChains(value);
        default -> {}
      }
    }
    if (title == null || effective == null || source == null || version < 1) {
      throw new IllegalArgumentException(
          "Knowledge document " + id + " is missing required metadata (title, version, effective, source)");
    }
    String body = String.join("\n", lines.subList(closing + 1, lines.size())).strip();
    return new KnowledgeDocument(id, title, version, effective, source, chains, merchantId, body);
  }

  private static List<Long> parseChains(String value) {
    String inner = value.trim();
    if (inner.startsWith("[") && inner.endsWith("]")) {
      inner = inner.substring(1, inner.length() - 1);
    }
    if (inner.isBlank()) {
      return List.of();
    }
    List<Long> chains = new ArrayList<>();
    for (String part : inner.split(",")) {
      chains.add(Long.parseLong(part.trim()));
    }
    return List.copyOf(chains);
  }
}
