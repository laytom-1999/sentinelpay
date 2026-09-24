package io.sentinelpay.agent.tool.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.web3j.abi.FunctionEncoder;
import org.web3j.abi.datatypes.Address;
import org.web3j.abi.datatypes.Function;
import org.web3j.abi.datatypes.generated.Bytes32;
import org.web3j.abi.datatypes.generated.Uint256;
import org.web3j.utils.Numeric;

/** Round-trips real encoded calldata and refuses unknown selectors or malformed input. */
class DecodeCalldataToolTest {
  private static final ActorPrincipal OPS_VIEWER =
      new ActorPrincipal(
          "ops-viewer",
          ActorType.HUMAN_OPERATOR,
          Set.of(ActorRole.OPS_VIEWER),
          Set.of("demo-merchant"),
          AuthenticationMethod.LOCAL_DEMO_BEARER);
  private static final String SPENDER = "0xaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  private static final String RECIPIENT = "0x2222222222222222222222222222222222222222";
  private static final String TOKEN = "0x1111111111111111111111111111111111111111";

  private final DecodeCalldataTool tool = new DecodeCalldataTool();

  @Test
  void decodesAnEncodedApproveCall() {
    String calldata =
        FunctionEncoder.encode(
            new Function(
                "approve",
                List.of(new Address(SPENDER), new Uint256(BigInteger.valueOf(12_500_000))),
                List.of()));

    Map<String, Object> result = tool.execute(OPS_VIEWER, Map.of("calldata", calldata));

    assertEquals("approve(address,uint256)", result.get("function"));
    assertEquals(SPENDER, result.get("spender"));
    assertEquals("12500000", result.get("amountAtomic"));
  }

  @Test
  void decodesAnEncodedPaymentRouterPayCall() {
    byte[] reference = Numeric.hexStringToByteArray(
        "0x0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
    String calldata =
        FunctionEncoder.encode(
            new Function(
                "pay",
                List.of(
                    new Address(TOKEN),
                    new Address(RECIPIENT),
                    new Uint256(BigInteger.valueOf(12_500_000)),
                    new Bytes32(reference)),
                List.of()));

    Map<String, Object> result = tool.execute(OPS_VIEWER, Map.of("calldata", calldata));

    assertEquals("pay(address,address,uint256,bytes32)", result.get("function"));
    assertEquals(TOKEN, result.get("token"));
    assertEquals(RECIPIENT, result.get("recipient"));
    assertEquals("12500000", result.get("amountAtomic"));
    assertTrue(String.valueOf(result.get("paymentReference")).startsWith("0x0123456789abcdef"));
  }

  @Test
  void reportsUnknownSelectorsInsteadOfGuessing() {
    Map<String, Object> result =
        tool.execute(OPS_VIEWER, Map.of("calldata", "0xdeadbeef" + "00".repeat(32)));

    assertEquals(false, result.get("decoded"));
    assertFalse(result.containsKey("function"));
  }

  @Test
  void rejectsNonHexAndTruncatedCalldata() {
    assertThrows(
        AgentToolException.class, () -> tool.execute(OPS_VIEWER, Map.of("calldata", "not-hex")));
    assertThrows(
        AgentToolException.class, () -> tool.execute(OPS_VIEWER, Map.of("calldata", "0x095e")));
    assertThrows(
        AgentToolException.class,
        () -> tool.execute(OPS_VIEWER, Map.of("calldata", "0x095ea7b3" + "00".repeat(16))));
  }
}
