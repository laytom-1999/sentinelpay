package io.sentinelpay.chain.indexer;

import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Logger;
import org.web3j.crypto.Hash;

/** Parses only the configured PaymentRouter PaymentExecuted ABI event. */
public final class PaymentRouterEventParser {
  private static final Logger LOGGER = Logger.getLogger(PaymentRouterEventParser.class.getName());
  private static final String PAYMENT_EXECUTED_SIGNATURE =
      "PaymentExecuted(address,address,address,uint256,bytes32)";
  private static final int EXPECTED_TOPIC_COUNT = 4;
  private static final int EXPECTED_DATA_LENGTH = 130;

  private final EvmAddress paymentRouterAddress;
  private final String paymentExecutedTopic;

  public PaymentRouterEventParser(EvmAddress paymentRouterAddress) {
    this.paymentRouterAddress =
        Objects.requireNonNull(paymentRouterAddress, "Payment router address must not be null");
    this.paymentExecutedTopic = Hash.sha3String(PAYMENT_EXECUTED_SIGNATURE);
  }

  public String paymentExecutedTopic() {
    return paymentExecutedTopic;
  }

  public EvmAddress paymentRouterAddress() {
    return paymentRouterAddress;
  }

  public Optional<PaymentExecutedEvent> parse(RawChainLog log) {
    Objects.requireNonNull(log, "Raw log must not be null");
    if (!paymentRouterAddress.equals(log.contractAddress())) {
      LOGGER.fine(() -> "Ignoring log from an unconfigured contract address");
      return Optional.empty();
    }
    if (log.topics().size() != EXPECTED_TOPIC_COUNT
        || !paymentExecutedTopic.equals(log.topics().getFirst())) {
      LOGGER.fine(() -> "Ignoring an unsupported contract event topic");
      return Optional.empty();
    }
    if (log.data().length() != EXPECTED_DATA_LENGTH) {
      throw new IllegalArgumentException("PaymentExecuted data must contain amount and payment reference");
    }
    List<String> topics = log.topics();
    return Optional.of(
        new PaymentExecutedEvent(
            log.key(),
            log.blockNumber(),
            log.blockHash(),
            log.contractAddress(),
            indexedAddress(topics.get(1)),
            indexedAddress(topics.get(2)),
            indexedAddress(topics.get(3)),
            new BigInteger(log.data().substring(2, 66), 16),
            "0x" + log.data().substring(66)));
  }

  private static EvmAddress indexedAddress(String topic) {
    return EvmAddress.parse("0x" + topic.substring(topic.length() - 40));
  }
}
