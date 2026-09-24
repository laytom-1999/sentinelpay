package io.sentinelpay.agent.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class KnowledgeBaseTest {
  private static final String STATE_MACHINE_DOC =
      """
      ---
      title: Payment state machine
      version: 1
      effective: 2026-08-04
      source: docs/SentinelPay-开发方案.md
      chains: [31337, 84532]
      ---

      # Payment state machine

      FINALIZED is the only completed successful state. CONFIRMED requires the confirmation
      threshold before a payment may be finalized.

      # Retries

      Any retry creates a new business action and never overwrites the original transaction hash.
      """;

  @Test
  void loaderParsesRequiredMetadata() {
    KnowledgeDocument document = new KnowledgeDocumentLoader().parse("payment-state-machine", STATE_MACHINE_DOC);

    assertEquals("Payment state machine", document.title());
    assertEquals(1, document.version());
    assertEquals("docs/SentinelPay-开发方案.md", document.source());
    assertEquals(List.of(31337L, 84532L), document.chains());
    assertTrue(document.body().contains("FINALIZED"));
  }

  @Test
  void loaderRejectsDocumentsWithoutRequiredMetadata() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new KnowledgeDocumentLoader().parse("broken", "# no front matter here"));
  }

  @Test
  void searchReturnsTheMostRelevantDocumentChunks() {
    KnowledgeBase knowledgeBase = newKnowledgeBase();
    knowledgeBase.rebuild(List.of(
        new KnowledgeDocumentLoader().parse("payment-state-machine", STATE_MACHINE_DOC),
        new KnowledgeDocumentLoader().parse(
            "reorg-handling",
            """
            ---
            title: Reorg handling
            version: 1
            effective: 2026-08-04
            source: docs/runbook.md
            chains: [31337]
            ---

            # Reorg handling

            A reorganization orphans previously canonical blocks and requires bounded rescans.
            """)));

    List<ChunkMatch> matches = knowledgeBase.search("confirmation threshold finalized", 3);

    assertTrue(matches.size() > 0);
    assertEquals("payment-state-machine", matches.getFirst().chunk().documentId());
  }

  @Test
  void rebuildReplacesThePreviousIndex() {
    KnowledgeBase knowledgeBase = newKnowledgeBase();
    knowledgeBase.ingest(new KnowledgeDocumentLoader().parse("payment-state-machine", STATE_MACHINE_DOC));
    int before = knowledgeBase.indexedChunks();
    assertTrue(before > 0);

    knowledgeBase.rebuild(List.of());

    assertEquals(0, knowledgeBase.indexedChunks());
    assertTrue(knowledgeBase.search("finalized", 3).isEmpty());
  }

  @Test
  void searchReturnsGlobalAndOwnMerchantEvidenceOnly() {
    KnowledgeBase knowledgeBase = newKnowledgeBase();
    KnowledgeDocumentLoader loader = new KnowledgeDocumentLoader();
    knowledgeBase.rebuild(
        List.of(
            loader.parse("global", merchantDocument("global", "shared finalized guidance")),
            loader.parse("merchant-a", merchantDocument("merchant-a", "merchant alpha exception")),
            loader.parse("merchant-b", merchantDocument("merchant-b", "merchant beta secret"))));

    List<ChunkMatch> matches = knowledgeBase.search("merchant beta secret", 10, "merchant-a");

    assertTrue(matches.stream().anyMatch(match -> match.chunk().documentId().equals("global")));
    assertTrue(matches.stream().anyMatch(match -> match.chunk().documentId().equals("merchant-a")));
    assertTrue(matches.stream().noneMatch(match -> match.chunk().documentId().equals("merchant-b")));
  }

  private static String merchantDocument(String merchant, String body) {
    return """
        ---
        title: Scoped runbook
        version: 1
        effective: 2026-08-04
        source: docs/scoped.md
        chains: [31337]
        merchant: %s
        ---

        %s
        """
        .formatted(merchant, body);
  }

  private static KnowledgeBase newKnowledgeBase() {
    return new KnowledgeBase(new InMemoryVectorStore(), new HashingEmbeddingModel(256), new DocumentChunker(1200));
  }
}
