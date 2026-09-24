package io.sentinelpay.agent.tool.impl;

import io.sentinelpay.agent.tool.AgentTool;
import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.agent.tool.ToolSchema;
import io.sentinelpay.domain.access.ActorPrincipal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.web3j.crypto.Hash;

/**
 * Decodes only the known SentinelPay ABI surface: ERC-20 approve/transfer and PaymentRouter pay.
 * Decoding is word-level ABI parsing; unknown selectors are reported as undecoded, never guessed.
 */
public final class DecodeCalldataTool implements AgentTool {
  public static final String NAME = "decode_calldata";

  private static final String APPROVE_SELECTOR = "0x095ea7b3";
  private static final String TRANSFER_SELECTOR = "0xa9059cbb";
  private static final String PAY_SELECTOR =
      Hash.sha3String("pay(address,address,uint256,bytes32)").substring(0, 10);
  private static final int WORD_CHARS = 64;

  private final ToolSchema schema =
      new ToolSchema(
          NAME,
          "Decodes known ERC-20 and PaymentRouter calldata; unknown selectors are not guessed.",
          true,
          ToolSupport.AGENT_ROLES,
          Map.of("calldata", new ToolSchema.ParamSpec("string", "Hex encoded calldata")),
          List.of("calldata"),
          List.of("INVALID_ARGUMENTS"));

  @Override
  public ToolSchema schema() {
    return schema;
  }

  @Override
  public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
    Object raw = arguments.get("calldata");
    if (!(raw instanceof String calldata) || !calldata.toLowerCase(Locale.ROOT).matches("^0x[0-9a-f]*$")) {
      throw new AgentToolException("INVALID_ARGUMENTS", "calldata must be a hex string");
    }
    if (calldata.length() < 10) {
      throw new AgentToolException("INVALID_ARGUMENTS", "calldata must contain a 4-byte selector");
    }
    String selector = calldata.substring(0, 10).toLowerCase(Locale.ROOT);
    List<String> words = words(calldata.substring(10));

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("selector", selector);
    if (selector.equals(APPROVE_SELECTOR)) {
      requireWords(selector, words, 2);
      result.put("function", "approve(address,uint256)");
      result.put("spender", address(words.get(0)));
      result.put("amountAtomic", amount(words.get(1)));
    } else if (selector.equals(TRANSFER_SELECTOR)) {
      requireWords(selector, words, 2);
      result.put("function", "transfer(address,uint256)");
      result.put("recipient", address(words.get(0)));
      result.put("amountAtomic", amount(words.get(1)));
    } else if (selector.equals(PAY_SELECTOR)) {
      requireWords(selector, words, 4);
      result.put("function", "pay(address,address,uint256,bytes32)");
      result.put("token", address(words.get(0)));
      result.put("recipient", address(words.get(1)));
      result.put("amountAtomic", amount(words.get(2)));
      result.put("paymentReference", "0x" + words.get(3));
    } else {
      result.put("decoded", false);
      result.put("reason", "Selector is not in the known ABI allow-list");
    }
    return result;
  }

  private static List<String> words(String data) {
    List<String> words = new ArrayList<>();
    for (int start = 0; start + WORD_CHARS <= data.length(); start += WORD_CHARS) {
      words.add(data.substring(start, start + WORD_CHARS));
    }
    return List.copyOf(words);
  }

  private static void requireWords(String selector, List<String> words, int expected) {
    if (words.size() < expected) {
      throw new AgentToolException(
          "INVALID_ARGUMENTS", "calldata for " + selector + " is truncated");
    }
  }

  private static String address(String word) {
    return "0x" + word.substring(WORD_CHARS - 40);
  }

  private static String amount(String word) {
    return new BigInteger(word, 16).toString();
  }
}
