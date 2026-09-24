package io.sentinelpay.chain.indexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;

class PaymentRouterEventParserTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress ROUTER =
      EvmAddress.parse("0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
  private static final EvmAddress PAYER =
      EvmAddress.parse("0x1111111111111111111111111111111111111111");
  private static final EvmAddress TOKEN =
      EvmAddress.parse("0x2222222222222222222222222222222222222222");
  private static final EvmAddress RECIPIENT =
      EvmAddress.parse("0x3333333333333333333333333333333333333333");

  @Test
  void parsesTheExpectedPaymentRouterEvent() {
    PaymentRouterEventParser parser = new PaymentRouterEventParser(ROUTER);
    RawChainLog log =
        new RawChainLog(
            CHAIN_ID,
            new TransactionHash(hash("b")),
            BigInteger.valueOf(4),
            BigInteger.valueOf(100),
            hash("c"),
            ROUTER,
            List.of(parser.paymentExecutedTopic(), topic(PAYER), topic(TOKEN), topic(RECIPIENT)),
            data(BigInteger.valueOf(12_500_000), hash("d")));

    PaymentExecutedEvent event = parser.parse(log).orElseThrow();

    assertEquals(PAYER, event.payer());
    assertEquals(TOKEN, event.token());
    assertEquals(RECIPIENT, event.recipient());
    assertEquals(new BigInteger("12500000"), event.amount());
    assertEquals(hash("d"), event.paymentReference());
    assertEquals(BigInteger.valueOf(4), event.key().logIndex());
  }

  @Test
  void ignoresALogFromAnUnexpectedContractOrTopic() {
    PaymentRouterEventParser parser = new PaymentRouterEventParser(ROUTER);
    RawChainLog unexpectedContract =
        new RawChainLog(
            CHAIN_ID,
            new TransactionHash(hash("b")),
            BigInteger.ZERO,
            BigInteger.ONE,
            hash("c"),
            EvmAddress.parse("0xffffffffffffffffffffffffffffffffffffffff"),
            List.of(parser.paymentExecutedTopic(), topic(PAYER), topic(TOKEN), topic(RECIPIENT)),
            data(BigInteger.ONE, hash("d")));
    RawChainLog unknownTopic =
        new RawChainLog(
            CHAIN_ID,
            new TransactionHash(hash("e")),
            BigInteger.ONE,
            BigInteger.ONE,
            hash("c"),
            ROUTER,
            List.of(hash("f"), topic(PAYER), topic(TOKEN), topic(RECIPIENT)),
            data(BigInteger.ONE, hash("d")));

    assertTrue(parser.parse(unexpectedContract).isEmpty());
    assertTrue(parser.parse(unknownTopic).isEmpty());
  }

  private static String topic(EvmAddress address) {
    return "0x" + "0".repeat(24) + address.canonical().substring(2);
  }

  private static String data(BigInteger amount, String paymentReference) {
    return String.format("0x%064x%s", amount, paymentReference.substring(2));
  }

  private static String hash(String nibble) {
    return "0x" + nibble.repeat(64);
  }
}
