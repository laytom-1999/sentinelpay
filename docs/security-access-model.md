# SentinelPay access and tenant model

## Invariants

- Every payment, reconciliation case, approval, event and AI-tool invocation is scoped to one `merchantId`.
- A caller cannot select an arbitrary merchant in a request body. Application services derive and validate the merchant from `ActorPrincipal`.
- Authorization occurs in an application service via `AuthorizationService`, not only through controller annotations.
- A denied resource access maps to `404 RESOURCE_NOT_FOUND`; it must not disclose whether another merchant's resource exists.
- Local demo bearer credentials are active only with the `local` Spring profile. The code stores only SHA-256 fingerprints; no plaintext credential appears in configuration.
- The explicit `oauth2-jwt` profile uses Spring Security OAuth2 Resource Server. It validates JWTs
  against the configured issuer and audience before mapping `sub`, `actor_type`, `roles`, and
  `merchant_scopes` into the same `ActorPrincipal` contract.
- The `local` and `oauth2-jwt` profiles are mutually exclusive. With neither profile active,
  business controllers still fail closed because no request-bound principal exists.
- The local MCP transport receives `ActorPrincipal` only from that bearer filter. Identity and
  merchant scope are never accepted from MCP arguments; cross-tenant reads retain non-disclosing
  not-found behavior.

## Role matrix

| Role | Principal type | Allowed actions inside merchant scope |
| --- | --- | --- |
| `MERCHANT_API` | service account | create/read payment; permitted merchant-scoped AI tools |
| `OPS_VIEWER` | human operator | read payment; permitted read-only AI tools |
| `OPS_OPERATOR` | human operator | read payment; open and record reconciliation work |
| `APPROVER` | human operator | read payment; approve/reject a payment action |
| `ADMIN` | administrator | all MVP actions; the only role permitted to carry the `*` merchant scope |

## Authentication adapters

`LocalBearerAuthenticationFilter` builds deterministic demo principals only in `local`.
`JwtActorPrincipalRequestFilter` maps a JWT that has already passed Resource Server verification in
`oauth2-jwt`. Both adapters populate the same request attribute, so payment, reconciliation, funds,
approval, and Agent authorization rules remain service-boundary rules rather than token-parser rules.

The JWT profile is a resource-server integration point, not a bundled identity provider or an IAM
administration product. Deployment operators still own issuer configuration, key rotation, client
registration, token issuance, and claim governance.

The read-only MCP endpoint is a second protocol adapter over the same principal and authorization
services, not a second identity system. It is local-only and does not weaken the future replacement
point.
