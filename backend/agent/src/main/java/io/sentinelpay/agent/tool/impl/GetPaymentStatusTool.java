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

/** Returns the minimal status view of one payment; no repository or persistence internals leak. */
public final class GetPaymentStatusTool implements AgentTool {
  public static final String NAME = "get_payment_status";

  private final PaymentIntentRepository payments;
  private final AuthorizationService authorization;
  private final ToolSchema schema =
      new ToolSchema(
          NAME,
          "Reads the state machine status and core fields of one payment.",
          true,
          ToolSupport.AGENT_ROLES,
          Map.of("paymentId", new ToolSchema.ParamSpec("uuid", "Payment identifier")),
          List.of("paymentId"),
          List.of("INVALID_SCOPE", "ACCESS_DENIED", "NOT_FOUND", "INVALID_ARGUMENTS"));

  public GetPaymentStatusTool(PaymentIntentRepository payments, AuthorizationService authorization) {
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
    PaymentIntent payment = ToolSupport.requirePayment(payments, merchantId, paymentId);

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("paymentId", payment.id().value().toString());
    result.put("merchantId", payment.merchantId().value());
    result.put("status", payment.status().name());
    result.put("chainId", payment.chainId().value());
    result.put("amountAtomic", payment.amount().value());
    result.put("tokenDecimals", payment.token().decimals());
    result.put("recipient", payment.recipient().canonical());
    result.put("createdAt", payment.createdAt().toString());
    result.put("updatedAt", payment.updatedAt().toString());
    return result;
  }
}
