package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.EvmAddress;
import java.util.Objects;

/** Deduplicated, canonical-aware event projection retained independently from payment state. */
public record IndexedChainEvent(
    ChainEventKey key,
    BlockHeader block,
    EvmAddress contractAddress,
    String eventType,
    String evidenceReference,
    boolean canonical) {
  public IndexedChainEvent {
    Objects.requireNonNull(key, "Event key must not be null");
    Objects.requireNonNull(block, "Block header must not be null");
    Objects.requireNonNull(contractAddress, "Contract address must not be null");
    Objects.requireNonNull(eventType, "Event type must not be null");
    Objects.requireNonNull(evidenceReference, "Evidence reference must not be null");
    if (!key.chainId().equals(block.chainId())) {
      throw new IllegalArgumentException("Event key and block must use the same chain");
    }
    if (eventType.isBlank()) {
      throw new IllegalArgumentException("Event type must not be blank");
    }
    evidenceReference = HexValues.hash(evidenceReference, "Evidence reference");
  }

  public IndexedChainEvent markNonCanonical() {
    return canonical ? new IndexedChainEvent(key, block, contractAddress, eventType, evidenceReference, false) : this;
  }
}
