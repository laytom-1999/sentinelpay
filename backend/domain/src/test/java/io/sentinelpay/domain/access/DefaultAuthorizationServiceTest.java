package io.sentinelpay.domain.access;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import org.junit.jupiter.api.Test;

class DefaultAuthorizationServiceTest {
  private final AuthorizationService authorizationService = new DefaultAuthorizationService();

  @Test
  void merchantServiceAccountCanCreateOnlyInsideItsOwnScope() {
    ActorPrincipal merchantApi =
        actor("merchant-api", Set.of(ActorRole.MERCHANT_API), Set.of("merchant-a"));

    assertDoesNotThrow(
        () -> authorizationService.authorize(merchantApi, "merchant-a", AccessAction.CREATE_PAYMENT));
    assertThrows(
        AccessDeniedException.class,
        () -> authorizationService.authorize(merchantApi, "merchant-b", AccessAction.CREATE_PAYMENT));
  }

  @Test
  void viewerCannotApproveAndOperatorCannotBypassTenantScope() {
    ActorPrincipal viewer = actor("viewer", Set.of(ActorRole.OPS_VIEWER), Set.of("merchant-a"));
    ActorPrincipal operator = actor("operator", Set.of(ActorRole.OPS_OPERATOR), Set.of("merchant-a"));

    assertThrows(
        AccessDeniedException.class,
        () -> authorizationService.authorize(viewer, "merchant-a", AccessAction.APPROVE_PAYMENT_ACTION));
    assertThrows(
        AccessDeniedException.class,
        () -> authorizationService.authorize(operator, "merchant-b", AccessAction.OPEN_RECONCILIATION_CASE));
  }

  @Test
  void approverAndDemoAdminHaveOnlyTheirDefinedCapabilities() {
    ActorPrincipal approver = actor("approver", Set.of(ActorRole.APPROVER), Set.of("merchant-a"));
    ActorPrincipal admin =
        new ActorPrincipal(
            "demo-admin",
            ActorType.LOCAL_DEMO_ADMIN,
            Set.of(ActorRole.ADMIN),
            Set.of(ActorPrincipal.ALL_MERCHANTS_SCOPE),
            AuthenticationMethod.LOCAL_DEMO_BEARER);

    assertDoesNotThrow(
        () -> authorizationService.authorize(approver, "merchant-a", AccessAction.APPROVE_PAYMENT_ACTION));
    assertThrows(
        AccessDeniedException.class,
        () -> authorizationService.authorize(approver, "merchant-a", AccessAction.CREATE_PAYMENT));
    assertDoesNotThrow(
        () -> authorizationService.authorize(admin, "merchant-any", AccessAction.OPEN_RECONCILIATION_CASE));
  }

  private ActorPrincipal actor(String actorId, Set<ActorRole> roles, Set<String> scopes) {
    return new ActorPrincipal(
        actorId,
        ActorType.HUMAN_OPERATOR,
        roles,
        scopes,
        AuthenticationMethod.LOCAL_DEMO_BEARER);
  }
}
