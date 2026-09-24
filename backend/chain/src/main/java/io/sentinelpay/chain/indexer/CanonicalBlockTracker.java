package io.sentinelpay.chain.indexer;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Validates parent continuity, retains orphaned evidence, and resolves a common ancestor by hash.
 * It deliberately stops the current scan on a reorg so the caller can rescan deterministically.
 */
public final class CanonicalBlockTracker {
  private static final int MAX_ANCESTOR_LOOKUPS = 128;

  private final CanonicalBlockStore blocks;
  private final ChainEventStore events;
  private final BlockHeaderSource headers;

  public CanonicalBlockTracker(
      CanonicalBlockStore blocks, ChainEventStore events, BlockHeaderSource headers) {
    this.blocks = Objects.requireNonNull(blocks, "Canonical block store must not be null");
    this.events = Objects.requireNonNull(events, "Chain event store must not be null");
    this.headers = Objects.requireNonNull(headers, "Block header source must not be null");
  }

  public BlockObservation observe(BlockHeader header) {
    Objects.requireNonNull(header, "Block header must not be null");
    if (blocks
        .findCanonicalByNumber(header.chainId(), header.number())
        .filter(existing -> existing.hash().equals(header.hash()))
        .isPresent()) {
      return BlockObservation.canonical(header);
    }
    if (header.number().signum() == 0) {
      if (blocks.findCanonicalByNumber(header.chainId(), BigInteger.ZERO).isPresent()) {
        throw new IllegalStateException("Genesis hash changed for the configured chain");
      }
      blocks.upsertCanonical(header);
      return BlockObservation.canonical(header);
    }

    // A stored block at this height may be stale after a restart; only the parent-hash chain
    // decides whether this header extends the canonical chain or requires a reorg resolution.
    return blocks
        .findCanonicalByHash(header.chainId(), header.parentHash())
        .filter(previous -> previous.number().equals(header.number().subtract(BigInteger.ONE)))
        .map(previous -> replaceBranch(header, previous, List.of(header)))
        .orElseGet(() -> replaceResolvedBranch(header));
  }

  private BlockObservation replaceBranch(
      BlockHeader head, BlockHeader commonAncestor, List<BlockHeader> replacementBranch) {
    List<BlockHeader> orphaned =
        blocks.markNonCanonicalAfter(commonAncestor.chainId(), commonAncestor.number());
    if (orphaned.isEmpty()) {
      for (BlockHeader replacement : replacementBranch) {
        blocks.upsertCanonical(replacement);
      }
      return BlockObservation.canonical(head);
    }
    events.markNonCanonical(
        commonAncestor.chainId(), orphaned.stream().map(BlockHeader::hash).collect(java.util.stream.Collectors.toUnmodifiableSet()));
    for (BlockHeader replacement : replacementBranch) {
      blocks.upsertCanonical(replacement);
    }
    return BlockObservation.reorg(
        head,
        new ReorgResolution(
            commonAncestor.chainId(),
            commonAncestor,
            orphaned,
            commonAncestor.number().add(BigInteger.ONE)));
  }

  private BlockObservation replaceResolvedBranch(BlockHeader head) {
    List<BlockHeader> branch = new ArrayList<>();
    BlockHeader candidate = head;
    for (int depth = 0; depth < MAX_ANCESTOR_LOOKUPS; depth++) {
      branch.add(candidate);
      BlockHeader commonAncestor =
          blocks
              .findCanonicalByHash(candidate.chainId(), candidate.parentHash())
              .orElse(null);
      if (commonAncestor != null) {
        Collections.reverse(branch);
        validateContiguousBranch(commonAncestor, branch);
        return replaceBranch(head, commonAncestor, List.copyOf(branch));
      }
      candidate =
          headers
              .byHash(candidate.chainId(), candidate.parentHash())
              .orElseThrow(
                  () ->
                      new IllegalStateException(
                          "Unable to resolve a common ancestor for block " + head.hash()));
    }
    throw new IllegalStateException("Reorg ancestor lookup exceeded " + MAX_ANCESTOR_LOOKUPS + " blocks");
  }

  private static void validateContiguousBranch(BlockHeader commonAncestor, List<BlockHeader> branch) {
    BlockHeader previous = commonAncestor;
    for (BlockHeader current : branch) {
      if (!current.chainId().equals(previous.chainId())
          || !current.number().equals(previous.number().add(BigInteger.ONE))
          || !current.parentHash().equals(previous.hash())) {
        throw new IllegalStateException("Resolved reorg branch is not contiguous");
      }
      previous = current;
    }
  }
}
