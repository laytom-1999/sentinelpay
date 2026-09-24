package io.sentinelpay.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.chain.indexer.BlockCursor;
import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.ChainEventKey;
import io.sentinelpay.chain.indexer.IndexedChainEvent;
import io.sentinelpay.chain.indexer.JdbcBlockCursorStore;
import io.sentinelpay.chain.indexer.JdbcCanonicalBlockStore;
import io.sentinelpay.chain.indexer.JdbcChainEventStore;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Real PostgreSQL verification of the chain-indexer JDBC adapters: dedup, cursor, reorg evidence. */
@Testcontainers(disabledWithoutDocker = true)
class ChainIndexerJdbcPostgresTest {
  private static final EvmAddress ROUTER =
      EvmAddress.parse("0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:0.8.1-pg17")
              .asCompatibleSubstituteFor("postgres"));

  private static JdbcChainEventStore events;
  private static JdbcBlockCursorStore cursors;
  private static JdbcCanonicalBlockStore blocks;

  @BeforeAll
  static void migrate() {
    PGSimpleDataSource dataSource = new PGSimpleDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUser(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
    events = new JdbcChainEventStore(dataSource);
    cursors = new JdbcBlockCursorStore(dataSource);
    blocks = new JdbcCanonicalBlockStore(dataSource);
  }

  @Test
  void duplicateEventsAreStoredOnceAndReadBackWithContinuityEvidence() {
    ChainId chainId = new ChainId(41_001);
    BlockHeader genesis = header(chainId, 0, "1", "f");
    BlockHeader first = header(chainId, 1, "2", "1");
    blocks.upsertCanonical(genesis);
    blocks.upsertCanonical(first);
    IndexedChainEvent event = event(chainId, first, "a", 0);

    assertTrue(events.recordIfAbsent(event));
    assertFalse(events.recordIfAbsent(event));

    List<IndexedChainEvent> stored = events.findByChainId(chainId);
    assertEquals(1, stored.size());
    IndexedChainEvent loaded = stored.getFirst();
    assertEquals(event.key(), loaded.key());
    assertEquals("PAYMENT_EXECUTED", loaded.eventType());
    assertEquals(event.evidenceReference(), loaded.evidenceReference());
    assertEquals(ROUTER, loaded.contractAddress());
    assertEquals(first.hash(), loaded.block().hash());
    assertEquals(first.parentHash(), loaded.block().parentHash());
    assertTrue(loaded.canonical());
  }

  @Test
  void cursorPersistsRestartPositionWithContinuityEvidence() {
    ChainId chainId = new ChainId(41_002);
    assertTrue(cursors.load(chainId).isEmpty());

    cursors.save(BlockCursor.initial(chainId));
    BlockCursor initial = cursors.load(chainId).orElseThrow();
    assertEquals(BigInteger.ZERO, initial.nextBlock());
    assertNull(initial.lastProcessedBlock());

    BlockHeader processed = header(chainId, 4, "4", "3");
    cursors.save(BlockCursor.after(processed));
    BlockCursor resumed = cursors.load(chainId).orElseThrow();
    assertEquals(BigInteger.valueOf(5), resumed.nextBlock());
    assertEquals(processed, resumed.lastProcessedBlock());

    BlockHeader later = header(chainId, 5, "5", "4");
    cursors.save(BlockCursor.after(later));
    assertEquals(BigInteger.valueOf(6), cursors.load(chainId).orElseThrow().nextBlock());
  }

  @Test
  void canonicalBlockStoreKeepsOrphanEvidenceAcrossReplacements() {
    ChainId chainId = new ChainId(41_003);
    BlockHeader genesis = header(chainId, 0, "1", "f");
    BlockHeader first = header(chainId, 1, "2", "1");
    BlockHeader oldSecond = header(chainId, 2, "3", "2");
    BlockHeader replacement = header(chainId, 2, "a", "2");
    blocks.upsertCanonical(genesis);
    blocks.upsertCanonical(first);
    blocks.upsertCanonical(oldSecond);

    List<BlockHeader> orphaned = blocks.markNonCanonicalAfter(chainId, BigInteger.ONE);

    assertEquals(List.of(oldSecond), orphaned);
    assertTrue(blocks.findCanonicalByHash(chainId, oldSecond.hash()).isEmpty());
    assertTrue(blocks.findCanonicalByNumber(chainId, BigInteger.valueOf(2)).isEmpty());

    blocks.upsertCanonical(replacement);
    assertEquals(replacement, blocks.findCanonicalByNumber(chainId, BigInteger.valueOf(2)).orElseThrow());
    assertEquals(replacement, blocks.findCanonicalByHash(chainId, replacement.hash()).orElseThrow());
    assertEquals(List.of(), blocks.markNonCanonicalAfter(chainId, BigInteger.valueOf(2)));
  }

  @Test
  void markNonCanonicalFlagsEventsForOrphanedBlocks() {
    ChainId chainId = new ChainId(41_004);
    BlockHeader genesis = header(chainId, 0, "1", "f");
    BlockHeader orphanedBlock = header(chainId, 1, "2", "1");
    blocks.upsertCanonical(genesis);
    blocks.upsertCanonical(orphanedBlock);
    events.recordIfAbsent(event(chainId, orphanedBlock, "b", 0));

    events.markNonCanonical(chainId, Set.of(orphanedBlock.hash()));

    assertFalse(events.findByChainId(chainId).getFirst().canonical());
  }

  private static BlockHeader header(ChainId chainId, long number, String hashNibble, String parentNibble) {
    return new BlockHeader(chainId, BigInteger.valueOf(number), hash(hashNibble), hash(parentNibble));
  }

  private static IndexedChainEvent event(ChainId chainId, BlockHeader block, String txNibble, long logIndex) {
    return new IndexedChainEvent(
        new ChainEventKey(chainId, new TransactionHash(hash(txNibble)), BigInteger.valueOf(logIndex)),
        block,
        ROUTER,
        "PAYMENT_EXECUTED",
        hash("e"),
        true);
  }

  private static String hash(String nibble) {
    return "0x" + nibble.repeat(64);
  }
}
