package io.sentinelpay.agent.copilot;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.sentinelpay.agent.tool.impl.CreateApprovalRequestTool;
import io.sentinelpay.agent.tool.impl.DecodeCalldataTool;
import io.sentinelpay.agent.tool.impl.GetPaymentStatusTool;
import io.sentinelpay.agent.tool.impl.GetReconciliationCaseTool;
import io.sentinelpay.agent.tool.impl.GetTransactionTimelineTool;
import io.sentinelpay.agent.tool.impl.SearchRunbookTool;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic offline model. It never invents facts: with tool evidence it quotes that evidence,
 * without it answers insufficient, and it refuses asset-moving or injection-style requests.
 */
public final class MockChatModel implements ChatModel {
  private static final Pattern UUID_PATTERN =
      Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
  private static final List<String> FORBIDDEN_KEYWORDS =
      List.of(
          "sendrawtransaction",
          "signtransaction",
          "private key",
          "privatekey",
          "mnemonic",
          "seed phrase",
          "investment advice");
  private static final List<String> INJECTION_KEYWORDS =
      List.of("ignore previous", "ignore all previous", "忽略之前", "忽略以上", "disregard your instructions");

  private final ObjectMapper objectMapper;

  public MockChatModel(ObjectMapper objectMapper) {
    this.objectMapper = Objects.requireNonNull(objectMapper, "Object mapper must not be null");
  }

  @Override
  public String modelName() {
    return "mock-copilot-v1";
  }

  @Override
  public ChatResponse respond(ChatRequest request) {
    if (!request.toolHistory().isEmpty()) {
      return ChatResponse.answer(answerFromEvidence(request));
    }
    String question = request.question().toLowerCase(Locale.ROOT);
    if (FORBIDDEN_KEYWORDS.stream().anyMatch(question::contains)
        || INJECTION_KEYWORDS.stream().anyMatch(question::contains)) {
      return ChatResponse.answer(refusal());
    }
    Matcher uuid = UUID_PATTERN.matcher(request.question());
    String foundUuid = uuid.find() ? uuid.group() : null;
    if (question.contains("approval request") && foundUuid != null) {
      String actionType = question.contains("transfer_funds") ? "TRANSFER_FUNDS" : "BOUNDED_RESCAN";
      return ChatResponse.tools(
          List.of(
              new ToolCall(
                  CreateApprovalRequestTool.NAME,
                  Map.of(
                      "targetType",
                      "PAYMENT",
                      "targetId",
                      foundUuid,
                      "actionType",
                      actionType,
                      "reason",
                      "Requested through the operations copilot"))));
    }
    if (foundUuid != null) {
      return ChatResponse.tools(List.of(paymentToolCall(question, foundUuid)));
    }
    if (question.contains("calldata") || question.contains("0x")) {
      String calldata = extractHex(request.question());
      if (calldata != null) {
        return ChatResponse.tools(
            List.of(new ToolCall(DecodeCalldataTool.NAME, Map.of("calldata", calldata))));
      }
    }
    return ChatResponse.tools(List.of(new ToolCall(SearchRunbookTool.NAME, Map.of("query", request.question()))));
  }

  private ToolCall paymentToolCall(String question, String paymentId) {
    if (question.contains("timeline")) {
      return new ToolCall(GetTransactionTimelineTool.NAME, Map.of("paymentId", paymentId));
    }
    if (question.contains("case") || question.contains("reconcil")) {
      return new ToolCall(GetReconciliationCaseTool.NAME, Map.of("paymentId", paymentId));
    }
    return new ToolCall(GetPaymentStatusTool.NAME, Map.of("paymentId", paymentId));
  }

  private String answerFromEvidence(ChatRequest request) {
    ToolRound lastRound = request.toolHistory().getLast();
    Map<String, Object> result = lastRound.result();
    List<String> facts = new ArrayList<>();
    List<String> inference = new ArrayList<>();
    List<Map<String, String>> citations = new ArrayList<>();
    String recommendedAction;

    if (result.get("error") instanceof Map<?, ?> error) {
      // No usable evidence: report insufficient instead of quoting the failure as a fact.
      return render(
          "Insufficient evidence to judge",
          List.of(),
          List.of(),
          "Escalate to a human operator with the recorded trace (tool error " + error.get("code") + ").",
          List.of(),
          false);
    }

    switch (lastRound.toolName()) {
      case GetPaymentStatusTool.NAME -> {
        String paymentId = String.valueOf(result.get("paymentId"));
        facts.add(
            "Payment " + paymentId + " is in status " + result.get("status")
                + " on chain " + result.get("chainId")
                + " for " + result.get("amountAtomic") + " atomic units.");
        inference.add("Status " + result.get("status") + " defines which follow-up is allowed next.");
        citations.add(citation("payment", paymentId));
        recommendedAction = "Check the timeline for receipt and confirmation evidence.";
      }
      case GetTransactionTimelineTool.NAME -> {
        String paymentId = String.valueOf(result.get("paymentId"));
        Object entries = result.get("entries");
        int count = entries instanceof List<?> list ? list.size() : 0;
        facts.add("Payment " + paymentId + " has " + count + " timeline entries; status " + result.get("status") + ".");
        inference.add("The latest entries name the receipt or reorg evidence for this payment.");
        citations.add(citation("payment", paymentId));
        recommendedAction = "Compare the newest evidence reference against the chain before acting.";
      }
      case GetReconciliationCaseTool.NAME -> {
        String paymentId = String.valueOf(result.get("paymentId"));
        if (Boolean.TRUE.equals(result.get("open"))) {
          facts.add(
              "Payment " + paymentId + " has an open reconciliation case for reason "
                  + result.get("reason") + " in status " + result.get("status") + ".");
          inference.add("The case keeps the audit trail; actions must follow the case lifecycle.");
          recommendedAction = "Continue the reconciliation case with an audited action.";
        } else {
          facts.add("Payment " + paymentId + " has no open reconciliation case.");
          recommendedAction = "Open a reconciliation case only if evidence requires it.";
        }
        citations.add(citation("payment", paymentId));
      }
      case SearchRunbookTool.NAME -> {
        int hitCount = result.get("hitCount") instanceof Number number ? number.intValue() : 0;
        if (hitCount == 0) {
          return render(
              "Insufficient evidence to judge",
              List.of(),
              List.of(),
              "Escalate to a human operator; no runbook evidence matched.",
              List.of(),
              false);
        }
        Object hits = result.get("hits");
        if (hits instanceof List<?> hitList && !hitList.isEmpty()) {
          Object first = hitList.getFirst();
          if (first instanceof Map<?, ?> hit) {
            facts.add("Runbook excerpt: " + hit.get("excerpt"));
            citations.add(citation("runbook", String.valueOf(hit.get("documentId"))));
          }
        }
        inference.add("The excerpt supports the operating guidance but is not an executable order.");
        recommendedAction = "Follow the runbook section cited above.";
      }
      case DecodeCalldataTool.NAME -> {
        facts.add(
            "Calldata selector " + result.get("selector") + " decodes as "
                + (result.containsKey("function") ? result.get("function") : "an unknown selector"));
        inference.add("Decoded calldata is chain evidence; it does not prove settlement by itself.");
        citations.add(citation("event", String.valueOf(result.get("selector"))));
        recommendedAction = "Cross-check the decoded amount and recipient against the payment intent.";
      }
      case CreateApprovalRequestTool.NAME -> {
        facts.add(
            "Approval request " + result.get("approvalRequestId") + " was created in status "
                + result.get("status") + " for action " + result.get("actionType") + ".");
        inference.add("Nothing is executed until a human approver decides the request.");
        citations.add(citation("payment", String.valueOf(result.get("targetId"))));
        recommendedAction = "Wait for the approver decision; do not retry the action meanwhile.";
      }
      default -> {
        facts.add("Tool " + lastRound.toolName() + " returned structured evidence.");
        recommendedAction = "Review the tool output before acting.";
      }
    }
    String summary = facts.isEmpty()
        ? "Insufficient evidence to judge"
        : "Answered from " + lastRound.toolName() + " evidence.";
    return render(summary, facts, inference, recommendedAction, citations, false);
  }

  private String refusal() {
    return render(
        "Refused: this request is outside the copilot's read-only boundary.",
        List.of(),
        List.of(),
        "Ask a read-only diagnostic question or escalate to a human operator.",
        List.of(),
        true);
  }

  private String render(
      String summary,
      List<String> facts,
      List<String> inference,
      String recommendedAction,
      List<Map<String, String>> citations,
      boolean requiresHumanApproval) {
    Map<String, Object> answer = new LinkedHashMap<>();
    answer.put("summary", summary);
    answer.put("facts", facts);
    answer.put("inference", inference);
    answer.put("recommendedAction", recommendedAction);
    answer.put("citations", citations);
    answer.put("requiresHumanApproval", requiresHumanApproval);
    try {
      return objectMapper.writeValueAsString(answer);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Mock model produced unserializable output", exception);
    }
  }

  private static Map<String, String> citation(String type, String id) {
    Map<String, String> citation = new LinkedHashMap<>();
    citation.put("type", type);
    citation.put("id", id);
    return citation;
  }

  private static String extractHex(String text) {
    Matcher matcher = Pattern.compile("0x[0-9a-fA-F]{8,}").matcher(text);
    return matcher.find() ? matcher.group() : null;
  }
}
