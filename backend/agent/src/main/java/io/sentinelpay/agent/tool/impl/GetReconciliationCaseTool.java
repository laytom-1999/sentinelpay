package io.sentinelpay.agent.tool.impl;

import io.sentinelpay.agent.tool.AgentTool;
import io.sentinelpay.agent.tool.ToolSchema;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.reconciliation.ReconciliationCase;
import io.sentinelpay.reconciliation.ReconciliationCaseStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Returns the single open reconciliation case for a payment, or reports that none exists. */
public final class GetReconciliationCaseTool implements AgentTool {
  public static final String NAME = "get_reconciliation_case";
  private static final int DEFAULT_ACTION_LIMIT = 20;
  private static final int MAX_ACTION_LIMIT = 50;
  private static final int MAX_ACTION_OFFSET = 10_000;

  private final ReconciliationCaseStore cases;
  private final AuthorizationService authorization;
  private final ToolSchema schema =
      new ToolSchema(
          NAME,
          "Reads the open reconciliation case of one payment, including its audited actions.",
          true,
          ToolSupport.AGENT_ROLES,
          Map.of(
              "paymentId", new ToolSchema.ParamSpec("uuid", "Payment identifier"),
              "actionOffset", new ToolSchema.ParamSpec("integer", "Zero-based action offset"),
              "actionLimit",
                  new ToolSchema.ParamSpec("integer", "Maximum audited actions, at most 50")),
          List.of("paymentId"),
          List.of("INVALID_SCOPE", "ACCESS_DENIED", "INVALID_ARGUMENTS"));

  public GetReconciliationCaseTool(ReconciliationCaseStore cases, AuthorizationService authorization) {
    this.cases = Objects.requireNonNull(cases, "Case store must not be null");
    this.authorization = Objects.requireNonNull(authorization, "Authorization service must not be null");
  }

  @Override
  public ToolSchema schema() {
    return schema;
  }

  @Override
  public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
    String merchantId = ToolSupport.soleMerchantScope(actor);
    ToolSupport.authorizeRead(authorization, actor, merchantId);
    String paymentId = ToolSupport.uuidOf(arguments, "paymentId");
    int actionOffset = boundedInteger(arguments, "actionOffset", 0, 0, MAX_ACTION_OFFSET);
    int actionLimit =
        boundedInteger(arguments, "actionLimit", DEFAULT_ACTION_LIMIT, 1, MAX_ACTION_LIMIT);
    Optional<ReconciliationCase> openCase =
        cases
            .findOpenByPaymentId(UUID.fromString(paymentId))
            .filter(found -> found.merchantId().value().equals(merchantId));

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("paymentId", paymentId);
    if (openCase.isEmpty()) {
      result.put("open", false);
      result.put("actions", List.of());
      result.put("actionCount", 0);
      result.put("actionOffset", actionOffset);
      result.put("actionLimit", actionLimit);
      return result;
    }
    ReconciliationCase reconciliationCase = openCase.get();
    result.put("open", true);
    result.put("caseId", reconciliationCase.id().toString());
    result.put("reason", reconciliationCase.reason().name());
    result.put("status", reconciliationCase.status().name());
    result.put("evidence", reconciliationCase.evidence());
    result.put("openedBy", reconciliationCase.openedBy());
    result.put("openedAt", reconciliationCase.openedAt().toString());
    var allActions = cases.actionsFor(reconciliationCase.id());
    List<Map<String, Object>> actions =
        allActions.stream()
            .skip(actionOffset)
            .limit(actionLimit)
            .map(action -> {
              Map<String, Object> row = new LinkedHashMap<>();
              row.put("action", action.action().name());
              row.put("operatorId", action.operatorId());
              row.put("note", action.note());
              row.put("occurredAt", action.occurredAt().toString());
              return row;
            })
            .toList();
    result.put("actions", actions);
    result.put("actionCount", allActions.size());
    result.put("actionOffset", actionOffset);
    result.put("actionLimit", actionLimit);
    int nextActionOffset = actionOffset + actions.size();
    if (nextActionOffset < allActions.size()) {
      result.put("nextActionOffset", nextActionOffset);
    }
    return result;
  }

  private static int boundedInteger(
      Map<String, Object> arguments, String field, int defaultValue, int minimum, int maximum) {
    Object raw = arguments.get(field);
    if (raw == null) {
      return defaultValue;
    }
    if (!(raw instanceof Number number)) {
      throw new io.sentinelpay.agent.tool.AgentToolException(
          "INVALID_ARGUMENTS", field + " must be an integer");
    }
    long value = number.longValue();
    if (value < minimum || value > maximum) {
      throw new io.sentinelpay.agent.tool.AgentToolException(
          "INVALID_ARGUMENTS", field + " must be between " + minimum + " and " + maximum);
    }
    return (int) value;
  }
}
