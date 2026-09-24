package io.sentinelpay.funds;

import io.sentinelpay.chain.indexer.BlockHeader;
import io.sentinelpay.chain.indexer.BlockRange;
import io.sentinelpay.chain.indexer.ChainEventStore;
import io.sentinelpay.chain.indexer.ChainLogSource;
import io.sentinelpay.chain.indexer.ChainRangeProcessor;
import io.sentinelpay.chain.indexer.Erc20TransferEvent;
import io.sentinelpay.chain.indexer.Erc20TransferEventParser;
import io.sentinelpay.chain.indexer.RawChainLog;
import io.sentinelpay.domain.model.ChainId;
import java.math.BigInteger;
import java.util.Map;
import java.util.Objects;

/** Queries each allow-listed token and promotes only transfers to registered deposit addresses. */
public final class Erc20DepositRangeProcessor implements ChainRangeProcessor {
  private final ChainLogSource logs;
  private final ChainEventStore chainEvents;
  private final Erc20TransferEventParser parser;
  private final AssetRegistry assets;
  private final DepositAddressRegistry addresses;
  private final DepositService deposits;

  public Erc20DepositRangeProcessor(
      ChainLogSource logs,
      ChainEventStore chainEvents,
      Erc20TransferEventParser parser,
      AssetRegistry assets,
      DepositAddressRegistry addresses,
      DepositService deposits) {
    this.logs = Objects.requireNonNull(logs, "Chain log source must not be null");
    this.chainEvents = Objects.requireNonNull(chainEvents, "Chain event store must not be null");
    this.parser = Objects.requireNonNull(parser, "Transfer parser must not be null");
    this.assets = Objects.requireNonNull(assets, "Asset registry must not be null");
    this.addresses = Objects.requireNonNull(addresses, "Address registry must not be null");
    this.deposits = Objects.requireNonNull(deposits, "Deposit service must not be null");
  }

  @Override
  public void process(
      ChainId chainId, BlockRange range, Map<BigInteger, BlockHeader> canonicalHeadersByNumber) {
    for (Asset asset : assets.findEnabledByChain(chainId)) {
      for (RawChainLog raw :
          logs.findLogs(chainId, range, asset.tokenAddress(), parser.transferTopic())) {
        Erc20TransferEvent transfer = parser.parse(raw).orElse(null);
        if (transfer == null || addresses.find(chainId, transfer.recipient()).isEmpty()) {
          continue;
        }
        BlockHeader header = canonicalHeadersByNumber.get(transfer.blockNumber());
        if (header == null) {
          throw new IllegalStateException("ERC20 log is outside the indexed block range");
        }
        chainEvents.recordIfAbsent(transfer.indexedEvent(header));
        deposits.detect(transfer).ifPresent(deposit -> deposits.markConfirming(deposit.id()));
      }
    }
  }
}
