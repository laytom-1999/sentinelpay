package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Retains both canonical and orphaned headers so a reorg has inspectable evidence. */
public final class InMemoryCanonicalBlockStore implements CanonicalBlockStore {
  private final List<StoredBlock> blocks = new ArrayList<>();

  @Override
  public synchronized Optional<BlockHeader> findCanonicalByNumber(ChainId chainId, BigInteger blockNumber) {
    return blocks.stream()
        .filter(block -> block.canonical() && block.header().chainId().equals(chainId))
        .map(StoredBlock::header)
        .filter(header -> header.number().equals(blockNumber))
        .findFirst();
  }

  @Override
  public synchronized Optional<BlockHeader> findCanonicalByHash(ChainId chainId, String blockHash) {
    String normalizedHash = HexValues.hash(blockHash, "Block hash");
    return blocks.stream()
        .filter(block -> block.canonical() && block.header().chainId().equals(chainId))
        .map(StoredBlock::header)
        .filter(header -> header.hash().equals(normalizedHash))
        .findFirst();
  }

  @Override
  public synchronized void upsertCanonical(BlockHeader header) {
    Objects.requireNonNull(header, "Block header must not be null");
    for (int index = 0; index < blocks.size(); index++) {
      StoredBlock existing = blocks.get(index);
      if (existing.header().equals(header)) {
        blocks.set(index, new StoredBlock(header, true));
        return;
      }
    }
    blocks.add(new StoredBlock(header, true));
  }

  @Override
  public synchronized List<BlockHeader> markNonCanonicalAfter(ChainId chainId, BigInteger blockNumber) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(blockNumber, "Block number must not be null");
    List<BlockHeader> orphaned = new ArrayList<>();
    for (int index = 0; index < blocks.size(); index++) {
      StoredBlock existing = blocks.get(index);
      if (existing.canonical()
          && existing.header().chainId().equals(chainId)
          && existing.header().number().compareTo(blockNumber) > 0) {
        blocks.set(index, new StoredBlock(existing.header(), false));
        orphaned.add(existing.header());
      }
    }
    return List.copyOf(orphaned);
  }

  private record StoredBlock(BlockHeader header, boolean canonical) {}
}
