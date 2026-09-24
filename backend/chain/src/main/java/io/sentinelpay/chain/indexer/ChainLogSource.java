package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.util.List;

/** Read-only, bounded log query boundary. An RPC adapter belongs behind this interface. */
public interface ChainLogSource {
  List<RawChainLog> findLogs(
      ChainId chainId, BlockRange range, EvmAddress contractAddress, String expectedTopic);
}
