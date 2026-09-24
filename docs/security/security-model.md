# Security model

SentinelPay applies authentication, role authorization, merchant scope, deterministic transaction
policy, and audit as separate controls. No single UI, language-model response, MCP schema, or approval
row grants asset authority by itself.

## Trust boundaries

```mermaid
flowchart LR
    Caller["API, UI, Agent or MCP caller"] --> Identity["Authentication adapter"]
    Identity --> Principal["ActorPrincipal"]
    Principal --> Authz["Role + permission + merchant scope"]
    Authz --> Service["Deterministic application service"]
    Service --> DB[("PostgreSQL evidence")]
    Service --> Gate["Signer / safe-action gate"]
    Gate --> Signer["Environment-supplied local/testnet key"]
    Signer --> RPC["Bounded EVM RPC"]
```

## Authentication profiles

- `local` installs fixed demo bearer credentials for loopback development. Credential plaintext is
  not stored in the YAML identity mapping. Actuator health endpoints remain separate.
- `oauth2-jwt` enables Spring Security Resource Server validation for issuer, signature, expiry, and
  audience. Tokens must provide `sub`, `actor_type`, array-valued `roles`, and array-valued
  `merchant_scopes`.
- the local and JWT adapters are mutually exclusive;
- with neither adapter enabled, application-level business services still require a trusted
  principal and reject business requests.

The repository does not include an identity provider or token-issuance service.

## Roles and permissions

V1 uses `MERCHANT_API`, `OPS_VIEWER`, `OPS_OPERATOR`, `APPROVER`, and `ADMIN`. Representative
boundaries are:

| Capability | Required authority |
| --- | --- |
| Create merchant payments and withdrawals | `MERCHANT_API` and matching scope |
| Read payment and funds evidence | `MERCHANT_API`, `OPS_VIEWER`, `OPS_OPERATOR`, `APPROVER`, or `ADMIN`, plus matching scope |
| Submit/replace ordinary withdrawal | Operations operator and matching scope |
| Draft/execute safe action | Operations operator and matching scope |
| Approve pending records or exact safe payload | Approver and matching scope |
| Apply reconciliation action | Operations operator and matching scope |
| Use copilot tools | `MERCHANT_API`, `OPS_VIEWER`, `OPS_OPERATOR`, or `ADMIN`, plus matching scope |

Controllers are not the only check. Services call the shared authorization policy so alternate
adapters such as Agent tools and MCP retain the same rule.

## Tenant isolation

Every business aggregate carries a merchant identity. Repository access is merchant-scoped and
service methods verify the caller before returning or mutating a resource. `ADMIN` may carry wildcard
scope; JWT conversion rejects wildcard scope for non-admin roles. Missing and out-of-scope resources
share not-found behavior where practical to reduce existence leakage.

Agent tools authorize before resource lookup, and MCP derives the same principal from transport
context. Retrieval filters global knowledge or the caller's merchant rather than searching every
tenant indiscriminately.

## Signing and transaction policy

Outgoing transactions and the signer are disabled by default. The implemented signer boundary is
for local/testnet demonstration and rejects mainnet in the safe-action policy. The EVM private key is
read from `SENTINEL_SIGNER_PRIVATE_KEY` in the process environment; requests, YAML examples, Agent
prompts, and MCP tools do not carry it.

Transactions are constructed by deterministic Java services from stored business intent. Signed raw
bytes and a local hash are persisted before broadcast. Primary/secondary RPC endpoints receive only
signed transactions and read calls, never the private key.

The [Safe Agent execution](safe-agent-execution.md) boundary additionally requires allow-lists,
amount/fee budgets, pinned simulation, exact-payload approval, policy-version check, an independent
signer gate, and a one-time lease.

## Agent and prompt-injection boundary

Questions, retrieved documents, model output, and tool output are untrusted. `AgentToolRegistry`
offers named, schema-validated operations only; it has no generic reflection, command, filesystem,
SQL, HTTP, signing, or broadcast ability. Resource authorization occurs in Java, not in a prompt.
Model-native automatic tool execution is disabled, and bounded tool execution returns to the
registry.

Instructions embedded in runbook content cannot enlarge the registry or caller role. Insufficient or
conflicting evidence produces a bounded fallback. The local MCP adapter narrows this surface to four
read-only tools.

## Approval boundary

A general approval request records a pending/approved/rejected/expired human decision for operational
follow-up. It does not execute assets. General approvals expire through lazy validation and a bounded
scheduler.

A safe-action approval is different: it binds one exact prepared payload, TTL, and policy version,
then must pass the signer gate and execution lease. Approval alone still is not signing authority.

## Secrets and configuration

- Real private keys, model API keys, bearer credentials, seed phrases, and customer data must not be
  committed.
- Example configuration contains placeholders and environment-variable references.
- Local generated configuration and `contracts/.env` are ignored; they are development inputs, not
  a public secret store.
- Agent audit stores a question digest and bounded metadata rather than the raw question or tool
  payload.
- Actuator exposure is limited to health/metrics/Prometheus endpoints used by the local stack.

Git ignore is not a substitute for history scanning. Release verification must scan both the current
tree and the Git history before publication.

## Audit and recovery

Payments, withdrawals, transactions, ledger journals, reconciliation actions, Agent calls, approvals,
and safe-action leases retain append-oriented or versioned evidence. Agent and MCP results fail closed
when their required audit write fails. Trace IDs connect HTTP responses, logs, metrics, and traces.

Audit records support investigation; they do not automatically prove business correctness. Chain
receipt/canonicality, database constraints, and deterministic service invariants remain the decision
sources.

## Explicit scope limits

V1 is not a mainnet custody system, HSM/KMS deployment, smart-contract audit, formal verification,
penetration-test report, sanctions engine, or production incident-response service. Those exclusions
must remain visible when adapting the reference implementation.
