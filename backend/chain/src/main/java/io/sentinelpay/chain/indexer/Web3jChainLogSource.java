package io.sentinelpay.chain.indexer;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import org.web3j.protocol.Web3j;
import org.web3j.protocol.core.DefaultBlockParameter;
import org.web3j.protocol.core.methods.request.EthFilter;
import org.web3j.protocol.core.methods.response.EthLog;
import org.web3j.protocol.core.methods.response.Log;

/** Read-only, bounded web3j log query restricted to one contract address and one event topic. */
public final class Web3jChainLogSource implements ChainLogSource {
  private final Web3j web3j;

  public Web3jChainLogSource(Web3j web3j) {
    this.web3j = Objects.requireNonNull(web3j, "Web3j client must not be null");
  }

  @Override
  public List<RawChainLog> findLogs(
      ChainId chainId, BlockRange range, EvmAddress contractAddress, String expectedTopic) {
    Objects.requireNonNull(chainId, "Chain ID must not be null");
    Objects.requireNonNull(range, "Block range must not be null");
    Objects.requireNonNull(contractAddress, "Contract address must not be null");
    Objects.requireNonNull(expectedTopic, "Expected topic must not be null");
    EthFilter filter =
        new EthFilter(
                DefaultBlockParameter.valueOf(range.fromInclusive()),
                DefaultBlockParameter.valueOf(range.toInclusive()),
                contractAddress.canonical())
            .addSingleTopic(HexValues.hash(expectedTopic, "Event topic"));
    try {
      List<EthLog.LogResult> results = web3j.ethGetLogs(filter).send().getLogs();
      return results.stream().map(result -> toRawLog(chainId, (Log) result.get())).toList();
    } catch (IOException exception) {
      throw new IllegalStateException("Log query failed for range " + range, exception);
    }
  }

  private static RawChainLog toRawLog(ChainId chainId, Log log) {
    return new RawChainLog(
        chainId,
        new TransactionHash(log.getTransactionHash().toLowerCase()),
        log.getLogIndex(),
        log.getBlockNumber(),
        log.getBlockHash().toLowerCase(),
        EvmAddress.parse(log.getAddress()),
        log.getTopics(),
        log.getData());
  }
}
