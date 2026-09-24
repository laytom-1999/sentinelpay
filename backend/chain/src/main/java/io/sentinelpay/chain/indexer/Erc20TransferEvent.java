package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.Objects;

/** Generic ERC20 Transfer evidence parsed without assuming a token name or decimals. */
public record Erc20TransferEvent(
    ChainEventKey key,
    BigInteger blockNumber,
    String blockHash,
    EvmAddress tokenAddress,
    EvmAddress sender,
    EvmAddress recipient,
    BigInteger amount) {
  public Erc20TransferEvent {
    Objects.requireNonNull(key, "Event key must not be null");
    Objects.requireNonNull(blockNumber, "Block number must not be null");
    Objects.requireNonNull(tokenAddress, "Token address must not be null");
    Objects.requireNonNull(sender, "Sender must not be null");
    Objects.requireNonNull(recipient, "Recipient must not be null");
    Objects.requireNonNull(amount, "Amount must not be null");
    if (blockNumber.signum() < 0 || amount.signum() < 0) {
      throw new IllegalArgumentException("Block number and amount must not be negative");
    }
    blockHash = HexValues.hash(blockHash, "Event block hash");
  }

  public IndexedChainEvent indexedEvent(BlockHeader header) {
    Objects.requireNonNull(header, "Block header must not be null");
    if (!key.chainId().equals(header.chainId())
        || !blockNumber.equals(header.number())
        || !blockHash.equals(header.hash())) {
      throw new IllegalArgumentException("Event does not match its indexed block header");
    }
    return new IndexedChainEvent(
        key, header, tokenAddress, "ERC20_TRANSFER", key.transactionHash().value(), true);
  }
}
