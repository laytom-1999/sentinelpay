package io.sentinelpay.agent.tool.impl;

import io.sentinelpay.agent.approval.ApprovalActionType;
import io.sentinelpay.agent.approval.ApprovalRequest;
import io.sentinelpay.agent.approval.ApprovalService;
import io.sentinelpay.agent.approval.ApprovalTargetType;
import io.sentinelpay.agent.tool.AgentTool;
import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.agent.tool.ToolSchema;
import io.sentinelpay.domain.access.ActorPrincipal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The single controlled side effect the copilot may trigger: creating a PENDING_APPROVAL request.
 * It references only existing resources and approved action types, never amounts or addresses,
 * and it never executes anything itself.
 */
public final class CreateApprovalRequestTool implements AgentTool {
  public static final String NAME = "create_approval_request";

  private final ApprovalService approvalService;
  private final ToolSchema schema =
      new ToolSchema(
          NAME,
          "Creates a pending approval request referencing an existing payment or case. "
              + "It never executes the action; a human approver decides it.",
          false,
          ToolSupport.AGENT_ROLES,
          Map.of(
              "targetType", new ToolSchema.ParamSpec("string", "PAYMENT or CASE"),
              "targetId", new ToolSchema.ParamSpec("uuid", "Existing payment or case identifier"),
              "actionType",
                  new ToolSchema.ParamSpec(
                      "string",
                      "One of RETRY_RECEIPT_LOOKUP, OPEN_RECONCILIATION_CASE, BOUNDED_RESCAN"),
              "reason", new ToolSchema.ParamSpec("string", "Why the action is proposed")),
          List.of("targetType", "targetId", "actionType", "reason"),
          List.of("INVALID_ARGUMENTS", "NOT_FOUND", "ACCESS_DENIED", "INVALID_SCOPE"));

  public CreateApprovalRequestTool(ApprovalService approvalService) {
    this.approvalService = Objects.requireNonNull(approvalService, "Approval service must not be null");
  }

  @Override
  public ToolSchema schema() {
    return schema;
  }

  @Override
  public Map<String, Object> execute(ActorPrincipal actor, Map<String, Object> arguments) {
    ApprovalTargetType targetType = enumOf(arguments, "targetType", ApprovalTargetType.class);
    ApprovalActionType actionType = enumOf(arguments, "actionType", ApprovalActionType.class);
    UUID targetId = UUID.fromString((String) arguments.get("targetId"));
    String reason = (String) arguments.get("reason");

    ApprovalRequest request = approvalService.create(actor, targetType, targetId, actionType, reason);

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("approvalRequestId", request.id().toString());
    result.put("status", request.status().name());
    result.put("targetType", request.targetType().name());
    result.put("targetId", request.targetId().toString());
    result.put("actionType", request.actionType().name());
    return result;
  }

  private static <E extends Enum<E>> E enumOf(
      Map<String, Object> arguments, String field, Class<E> enumType) {
    Object value = arguments.get(field);
    if (!(value instanceof String text)) {
      throw new AgentToolException("INVALID_ARGUMENTS", field + " must be a string");
    }
    try {
      return Enum.valueOf(enumType, text.trim().toUpperCase(java.util.Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new AgentToolException(
          "INVALID_ARGUMENTS", field + " must be one of the approved values");
    }
  }
}
