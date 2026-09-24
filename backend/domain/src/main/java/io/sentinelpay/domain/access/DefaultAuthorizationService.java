package io.sentinelpay.domain.access;

import java.util.Objects;
import java.util.Set;

/** Stateless baseline RBAC and tenant-scope policy for the SentinelPay MVP. */
public final class DefaultAuthorizationService implements AuthorizationService {
  private static final Set<ActorRole> PAYMENT_READERS =
      Set.of(
          ActorRole.MERCHANT_API,
          ActorRole.OPS_VIEWER,
          ActorRole.OPS_OPERATOR,
          ActorRole.APPROVER,
          ActorRole.ADMIN);
  private static final Set<ActorRole> AGENT_TOOL_USERS =
      Set.of(ActorRole.MERCHANT_API, ActorRole.OPS_VIEWER, ActorRole.OPS_OPERATOR, ActorRole.ADMIN);

  @Override
  public void authorize(ActorPrincipal actor, String merchantId, AccessAction action) {
    Objects.requireNonNull(actor, "actor must not be null");
    Objects.requireNonNull(merchantId, "merchantId must not be null");
    Objects.requireNonNull(action, "action must not be null");
    if (merchantId.isBlank() || !actor.hasMerchantScope(merchantId) || !hasRoleFor(action, actor)) {
      throw new AccessDeniedException();
    }
  }

  private boolean hasRoleFor(AccessAction action, ActorPrincipal actor) {
    if (actor.hasRole(ActorRole.ADMIN)) {
      return true;
    }
    return switch (action) {
      case CREATE_PAYMENT, CREATE_WITHDRAWAL -> actor.hasRole(ActorRole.MERCHANT_API);
      case SUBMIT_WITHDRAWAL, DRAFT_SAFE_ACTION, EXECUTE_SAFE_ACTION ->
          actor.hasRole(ActorRole.OPS_OPERATOR);
      case READ_PAYMENT, READ_FUNDS -> hasAnyRole(actor, PAYMENT_READERS);
      case OPEN_RECONCILIATION_CASE, RECORD_RECONCILIATION_ACTION ->
          actor.hasRole(ActorRole.OPS_OPERATOR);
      case APPROVE_PAYMENT_ACTION, APPROVE_SAFE_ACTION -> actor.hasRole(ActorRole.APPROVER);
      case USE_AGENT_TOOL -> hasAnyRole(actor, AGENT_TOOL_USERS);
    };
  }

  private boolean hasAnyRole(ActorPrincipal actor, Set<ActorRole> allowedRoles) {
    return actor.roles().stream().anyMatch(allowedRoles::contains);
  }
}
