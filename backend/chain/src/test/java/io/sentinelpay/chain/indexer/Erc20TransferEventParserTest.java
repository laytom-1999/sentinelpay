package io.sentinelpay.chain.indexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.chain.gateway.TransactionHash;
import io.sentinelpay.domain.model.ChainId;
import io.sentinelpay.domain.model.EvmAddress;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.Test;

class Erc20TransferEventParserTest {
  private static final ChainId CHAIN_ID = new ChainId(31_337);
  private static final EvmAddress TOKEN =
      EvmAddress.parse("0x1111111111111111111111111111111111111111");
  private static final EvmAddress SENDER =
      EvmAddress.parse("0x2222222222222222222222222222222222222222");
  private static final EvmAddress RECIPIENT =
      EvmAddress.parse("0x3333333333333333333333333333333333333333");

  @Test
  void parsesStandardTransferWithoutTokenSpecificMetadata() {
    Erc20TransferEventParser parser = new Erc20TransferEventParser();
    BigInteger amount = BigInteger.ONE.shiftLeft(200);

    Erc20TransferEvent event = parser.parse(log(parser, amount)).orElseThrow();

    assertEquals(TOKEN, event.tokenAddress());
    assertEquals(SENDER, event.sender());
    assertEquals(RECIPIENT, event.recipient());
    assertEquals(amount, event.amount());
  }

  @Test
  void ignoresOtherTopicsAndRejectsMalformedTransferData() {
    Erc20TransferEventParser parser = new Erc20TransferEventParser();
    RawChainLog other =
        new RawChainLog(
            CHAIN_ID,
            new TransactionHash(hash("01")),
            BigInteger.ZERO,
            BigInteger.TEN,
            hash("10"),
            TOKEN,
            List.of(hash("ff"), topicAddress(SENDER), topicAddress(RECIPIENT)),
            uint256(BigInteger.ONE));
    assertTrue(parser.parse(other).isEmpty());

    RawChainLog malformed =
        new RawChainLog(
            CHAIN_ID,
            new TransactionHash(hash("02")),
            BigInteger.ZERO,
            BigInteger.TEN,
            hash("10"),
            TOKEN,
            List.of(parser.transferTopic(), topicAddress(SENDER), topicAddress(RECIPIENT)),
            "0x01");
    assertThrows(IllegalArgumentException.class, () -> parser.parse(malformed));
  }

  private static RawChainLog log(Erc20TransferEventParser parser, BigInteger amount) {
    return new RawChainLog(
        CHAIN_ID,
        new TransactionHash(hash("01")),
        BigInteger.valueOf(7),
        BigInteger.TEN,
        hash("10"),
        TOKEN,
        List.of(parser.transferTopic(), topicAddress(SENDER), topicAddress(RECIPIENT)),
        uint256(amount));
  }

  private static String topicAddress(EvmAddress address) {
    return "0x" + "00".repeat(12) + address.canonical().substring(2);
  }

  private static String uint256(BigInteger value) {
    return "0x" + String.format("%064x", value);
  }

  private static String hash(String octet) {
    return "0x" + octet.repeat(32);
  }
}
