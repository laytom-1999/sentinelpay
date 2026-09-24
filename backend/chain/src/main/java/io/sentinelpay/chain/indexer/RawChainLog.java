package io.sentinelpay.chain.indexer;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;

/** Untrusted log payload returned by an RPC adapter before contract/topic validation. */
public record RawChainLog(
    ChainId chainId,
    TransactionHash transactionHash,
    BigInteger logIndex,
    BigInteger blockNumber,
    String blockHash,
    EvmAddress contractAddress,
    List<String> topics,
    String data) {
  public RawChainLog {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(transactionHash, "Transaction hash must not be null");
    Objects.requireNonNull(logIndex, "Log index must not be null");
    Objects.requireNonNull(blockNumber, "Block number must not be null");
    Objects.requireNonNull(contractAddress, "Contract address must not be null");
    Objects.requireNonNull(topics, "Log topics must not be null");
    if (logIndex.signum() < 0 || blockNumber.signum() < 0) {
      throw new IllegalArgumentException("Log index and block number must not be negative");
    }
    blockHash = HexValues.hash(blockHash, "Log block hash");
    topics = topics.stream().map(topic -> HexValues.hash(topic, "Log topic")).toList();
    data = HexValues.data(data, "Log data");
  }

  public ChainEventKey key() {
    return new ChainEventKey(chainId, transactionHash, logIndex);
  }
}
