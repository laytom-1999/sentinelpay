package io.sentinelpay.agent.tool.impl;

import io.sentinelpay.domain.access.AccessAction;
import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.AuthorizationService;
import io.sentinelpay.agent.tool.AgentToolException;
import io.sentinelpay.domain.payment.PaymentIntent;
import io.sentinelpay.payment.PaymentIntentRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Shared role set and tenant resolution for copilot tools. */
final class ToolSupport {
  static final Set<ActorRole> AGENT_ROLES =
      Set.of(ActorRole.MERCHANT_API, ActorRole.OPS_VIEWER, ActorRole.OPS_OPERATOR, ActorRole.ADMIN);

  private ToolSupport() {}

  /** The copilot runs for one merchant scope; wildcard or multi-scope identities cannot query. */
  static String soleMerchantScope(ActorPrincipal actor) {
    List<String> scopes = actor.merchantScopes().stream().filter(scope -> !scope.equals("*")).toList();
    if (scopes.size() != 1) {
      throw new AgentToolException("INVALID_SCOPE", "A single merchant scope is required");
    }
    return scopes.getFirst();
  }

  static void authorizeRead(AuthorizationService authorization, ActorPrincipal actor, String merchantId) {
    authorization.authorize(actor, merchantId, AccessAction.READ_PAYMENT);
  }

  static String uuidOf(Map<String, Object> arguments, String field) {
    Object value = arguments.get(field);
    if (!(value instanceof String text)) {
      throw new AgentToolException("INVALID_ARGUMENTS", field + " must be a UUID string");
    }
    try {
      UUID.fromString(text);
    } catch (IllegalArgumentException exception) {
      throw new AgentToolException("INVALID_ARGUMENTS", field + " must be a UUID string");
    }
    return text;
  }

  static PaymentIntent requirePayment(
      PaymentIntentRepository payments, String merchantId, String paymentId) {
    return payments
        .findByMerchantIdAndId(merchantId, UUID.fromString(paymentId))
        .orElseThrow(() -> new AgentToolException("NOT_FOUND", "Payment was not found"));
  }
}
