package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.web3j.crypto.Hash;

/** Strict parser for the standard ERC20 {@code Transfer(address,address,uint256)} event. */
public final class Erc20TransferEventParser {
  private static final String TRANSFER_SIGNATURE = "Transfer(address,address,uint256)";
  private static final int EXPECTED_TOPIC_COUNT = 3;
  private static final int EXPECTED_DATA_LENGTH = 66;

  private final String transferTopic = Hash.sha3String(TRANSFER_SIGNATURE);

  public String transferTopic() {
    return transferTopic;
  }

  public Optional<Erc20TransferEvent> parse(RawChainLog log) {
    Objects.requireNonNull(log, "Raw log must not be null");
    if (log.topics().size() != EXPECTED_TOPIC_COUNT
        || !transferTopic.equals(log.topics().getFirst())) {
      return Optional.empty();
    }
    if (log.data().length() != EXPECTED_DATA_LENGTH) {
      throw new IllegalArgumentException("ERC20 Transfer data must contain one uint256 amount");
    }
    List<String> topics = log.topics();
    return Optional.of(
        new Erc20TransferEvent(
            log.key(),
            log.blockNumber(),
            log.blockHash(),
            log.contractAddress(),
            indexedAddress(topics.get(1)),
            indexedAddress(topics.get(2)),
            new BigInteger(log.data().substring(2), 16)));
  }

  private static EvmAddress indexedAddress(String topic) {
    return EvmAddress.parse("0x" + topic.substring(topic.length() - 40));
  }
}
