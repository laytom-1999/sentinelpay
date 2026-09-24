package io.sentinelpay.app.access;

import io.sentinelpay.domain.access.ActorPrincipal;
import io.sentinelpay.domain.access.ActorRole;
import io.sentinelpay.domain.access.ActorType;
import io.sentinelpay.domain.access.AuthenticationMethod;
import io.sentinelpay.domain.model.RequestHash;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fixed local-only identity fixtures. Only SHA-256 token fingerprints are stored; no plaintext
 * credential is included in application configuration.
 */
@Component
@Profile("local")
public final class LocalDemoIdentityRegistry {
  private final Map<String, ActorPrincipal> identitiesByTokenHash =
      Map.of(
          "ed0882d1007a77aea24163a4dd68fd0fe2792d6233b47040162d7bd17d8539ec",
          principal("demo-merchant-api", ActorType.SERVICE_ACCOUNT, Set.of(ActorRole.MERCHANT_API), Set.of("demo-merchant")),
          "4e4495192ef0baf6185a8afb0706ca118a533e5c578513d2ab24972e3b7dfeed",
          principal("demo-ops-viewer", ActorType.HUMAN_OPERATOR, Set.of(ActorRole.OPS_VIEWER), Set.of("demo-merchant")),
          "67f9c41e675815ccf13a21cafd40c4565c146d468b6695d7e72674aae6f10072",
          principal("demo-ops-operator", ActorType.HUMAN_OPERATOR, Set.of(ActorRole.OPS_OPERATOR), Set.of("demo-merchant")),
          "3cd23e5c2fadbf69d66c50fb721ed4c6dfd750ed66e6466bd58697a5e598e6fa",
          principal("demo-approver", ActorType.HUMAN_OPERATOR, Set.of(ActorRole.APPROVER), Set.of("demo-merchant")),
          "39ff36b1ae214cc392735ddd04837e69f6d3841727c34ab443a1b5b7a30462a9",
          principal("demo-admin", ActorType.LOCAL_DEMO_ADMIN, Set.of(ActorRole.ADMIN), Set.of(ActorPrincipal.ALL_MERCHANTS_SCOPE)));

  public Optional<ActorPrincipal> authenticate(String bearerToken) {
    if (bearerToken == null || bearerToken.isBlank()) {
      return Optional.empty();
    }
    return Optional.ofNullable(
        identitiesByTokenHash.get(RequestHash.sha256OfCanonicalUtf8(bearerToken).value()));
  }

  private static ActorPrincipal principal(
      String actorId, ActorType actorType, Set<ActorRole> roles, Set<String> merchantScopes) {
    return new ActorPrincipal(
        actorId, actorType, roles, merchantScopes, AuthenticationMethod.LOCAL_DEMO_BEARER);
  }
}
