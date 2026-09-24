package io.sentinelpay.agent.tool.impl;

import io.sentinelpay.agent.tool.AgentTool;
import io.sentinelpay.agent.tool.ToolSchema;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.payment.PaymentIntentRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Returns the append-only timeline facts of one payment, including chain evidence references. */
public final class GetTransactionTimelineTool implements AgentTool {
  public static final String NAME = "get_transaction_timeline";
  private static final int DEFAULT_LIMIT = 25;
  private static final int MAX_LIMIT = 50;
  private static final int MAX_OFFSET = 10_000;

  private final PaymentIntentRepository payments;
  private final AuthorizationService authorization;
  private final ToolSchema schema =
      new ToolSchema(
          NAME,
          "Reads the business and chain timeline entries of one payment.",
          true,
          ToolSupport.AGENT_ROLES,
          Map.of(
              "paymentId", new ToolSchema.ParamSpec("uuid", "Payment identifier"),
              "offset", new ToolSchema.ParamSpec("integer", "Zero-based timeline offset"),
              "limit", new ToolSchema.ParamSpec("integer", "Maximum timeline entries, at most 50")),
          List.of("paymentId"),
          List.of("INVALID_SCOPE", "ACCESS_DENIED", "NOT_FOUND", "INVALID_ARGUMENTS"));

  public GetTransactionTimelineTool(
      PaymentIntentRepository payments, AuthorizationService authorization) {
    this.payments = Objects.requireNonNull(payments, "Payment repository must not be null");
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
    int offset = boundedInteger(arguments, "offset", 0, 0, MAX_OFFSET);
    int limit = boundedInteger(arguments, "limit", DEFAULT_LIMIT, 1, MAX_LIMIT);
    PaymentIntent payment = ToolSupport.requirePayment(payments, merchantId, paymentId);

    List<Map<String, Object>> entries =
        payment.timeline().stream()
            .skip(offset)
            .limit(limit)
            .map(entry -> {
              Map<String, Object> row = new LinkedHashMap<>();
              row.put("type", entry.type().name());
              row.put("status", entry.status().name());
              row.put("occurredAt", entry.occurredAt().toString());
              row.put("actorType", entry.actorType().name());
              row.put("evidenceReference", entry.evidenceReference());
              return row;
            })
            .toList();
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("paymentId", payment.id().value().toString());
    result.put("status", payment.status().name());
    result.put("entries", entries);
    result.put("totalCount", payment.timeline().size());
    result.put("offset", offset);
    result.put("limit", limit);
    int nextOffset = offset + entries.size();
    if (nextOffset < payment.timeline().size()) {
      result.put("nextOffset", nextOffset);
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
