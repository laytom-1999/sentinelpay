# SentinelPay API access contract

The machine-readable OpenAPI 3.1 description is maintained in [`openapi.yaml`](./openapi.yaml).
This document explains behavioral and safety semantics that are intentionally more detailed than
the wire schema.

Every business endpoint requires:

```http
Authorization: Bearer <credential>
X-Trace-Id: <optional-client-trace-id>
```

The `local` profile provides fixed demo identities only for automated tests and local demonstration. Its configuration names only actor and merchant IDs; bearer credential plaintext is not stored in configuration files. The mutually exclusive `oauth2-jwt` profile uses Spring Security Resource Server to validate issuer, signature, expiry and audience, then requires `sub`, `actor_type`, array-valued `roles`, and array-valued `merchant_scopes` claims. Normal/default profiles do not enable either authentication adapter, so business endpoints fail closed without a request principal.

## Stable access errors

| Situation | HTTP status | Error code |
| --- | --- | --- |
| Missing, malformed, invalid, or claim-incomplete bearer credential | 401 | `UNAUTHENTICATED` |
| Missing resource or caller outside merchant scope | 404 | `RESOURCE_NOT_FOUND` |
| Idempotency key reused with another canonical request | 409 | `IDEMPOTENCY_KEY_REUSED` |

Business request DTOs may contain a display-only merchant reference for diagnostics, but services must reject a value that differs from the authenticated principal's scope.

## Payment API (plan 03)

All payment resources are merchant scoped. The API derives the merchant from the authenticated
principal; the create request does not accept a caller-controlled merchant ID. This initial API
supports principals with exactly one concrete merchant scope. Local administrators with the `*`
scope are intentionally not a bypass path.

### Create a payment intent

```http
POST /api/v1/payments
Authorization: Bearer <credential>
Idempotency-Key: payment-create-key-00001
Content-Type: application/json
```

```json
{
  "chainId": 31337,
  "tokenAddress": "0x1111111111111111111111111111111111111111",
  "tokenDecimals": 6,
  "amountAtomic": "12500000",
  "recipient": "0x2222222222222222222222222222222222222222"
}
```

`amountAtomic` is a positive canonical integer string. Addresses are validated and stored in lower
case. The service derives `paymentReference` from the generated payment ID; clients cannot set it.

- A first request returns `201 Created`.
- The same merchant, key, and canonical request return `200 OK` with the original payment.
- The same merchant and key with a different canonical request return `409 IDEMPOTENCY_KEY_REUSED`.

### Read a payment and its timeline

```http
GET /api/v1/payments/{paymentId}
GET /api/v1/payments/{paymentId}/timeline
Authorization: Bearer <credential>
```

The payment response includes UUID `id`, `CREATED` status, chain and token configuration,
`amountAtomic`, recipient, derived `paymentReference`, UTC timestamps, and append-only timeline.
The timeline endpoint returns only timeline entries. Resources outside the caller's merchant scope,
or missing resources, return `404 RESOURCE_NOT_FOUND`.

### Request a test-only chain submission (plans 04/17)

```http
POST /api/v1/payments/{paymentId}/submit
Authorization: Bearer <credential>
```

This endpoint never accepts a private key, recipient override, amount override, transaction hash,
or caller-provided reference. It uses only the previously created payment intent and is intended
solely for an explicitly enabled `local` or `testnet` chain profile. The backend first persists an
immutable operation, nonce reservation, unsigned EIP-1559 intent, and signed local hash before it
broadcasts. ERC20 approval and the Router payment are separate operations and normally consume two
consecutive nonces. A successful controlled submission moves the payment through
`SUBMISSION_REQUESTED` to `SUBMITTED`.

An explicit node rejection ends at `SUBMISSION_FAILED`. A transport timeout after signed bytes may
have reached a provider instead ends at `BROADCAST_UNKNOWN`; a repeated submit request resumes the
same operation, checks the local transaction hash, and may rebroadcast only the exact persisted
signed bytes. It does not allocate another nonce or sign another business transaction. Replacement
is never automatic and has no public V1 endpoint.

The default profile has no enabled chain gateway and returns `503 CHAIN_SUBMISSION_DISABLED` without
changing the payment. Receipt tracking and finality updates are service/worker operations, not a
caller-controlled status update endpoint.

## Payment error codes

| Situation | HTTP status | Error code |
| --- | --- | --- |
| Missing or invalid request field/header | 400 | `INVALID_REQUEST` |
| No authenticated principal | 401 | `UNAUTHENTICATED` |
| Payment outside scope or absent | 404 | `RESOURCE_NOT_FOUND` |
| Same idempotency key with another request | 409 | `IDEMPOTENCY_KEY_REUSED` |
| Illegal aggregate lifecycle transition | 409 | `INVALID_PAYMENT_STATE_TRANSITION` |
| Chain submission disabled for the active profile | 503 | `CHAIN_SUBMISSION_DISABLED` |

## Durable transaction evidence (plan 17)

```http
GET /api/v1/transactions
GET /api/v1/transactions/operations?paymentId={paymentId}
Authorization: Bearer <credential>
```

The first endpoint retains the compact payment transaction/receipt projection used by the
operations console. The second returns merchant-scoped `transaction_operation` records and their
append-only attempts, including operation type, nonce, EIP-1559 fee fields, unsigned/signed hashes,
provider result, replacement link, and lifecycle status. It intentionally never returns raw signed
transaction bytes, private key material, or a mutation/rebroadcast capability.

## ERC20 deposits and funds ledger (plan 18)

```http
GET /api/v1/deposits
GET /api/v1/deposits/{depositId}
GET /api/v1/balances?chainId={chainId}&tokenAddress={tokenAddress}
GET /api/v1/ledger/journals
GET /api/v1/ledger/journals/{journalId}/entries
Authorization: Bearer <credential>
```

These endpoints are read-only and require one concrete merchant scope plus `READ_FUNDS` permission.
An out-of-scope deposit or journal returns the same `404 RESOURCE_NOT_FOUND` response as a missing
resource. Tokens and recipient addresses are accepted only from the configured registries; there is
no API for token discovery, address derivation, key custody, sweep, or balance mutation.

A detected ERC20 `Transfer` remains `DETECTED`/`CONFIRMING` and does not affect available balance
until the configured confirmation count is reached. The resulting `DEPOSIT_CREDIT` journal debits
`ASSET_CLEARING` and credits `MERCHANT_AVAILABLE` for the same asset and amount. `availableAtomic`
and `frozenAtomic` are integer strings derived from immutable entries, never writable fields. If a
credited event becomes non-canonical, a new `DEPOSIT_REVERSAL` journal references the original;
the original journal and chain evidence remain queryable.

## ERC20 withdrawals, freeze, and settlement (plan 19)

```http
POST /api/v1/withdrawals
GET /api/v1/withdrawals
GET /api/v1/withdrawals/{withdrawalId}
POST /api/v1/withdrawals/{withdrawalId}/submit
POST /api/v1/withdrawals/{withdrawalId}/replace
GET /api/v1/withdrawals/{withdrawalId}/operations
GET /api/v1/withdrawals/{withdrawalId}/reconciliation-case
Authorization: Bearer <credential>
Idempotency-Key: withdrawal-create-key-00001
```

Creation accepts only `chainId`, an allow-listed `tokenAddress`, a canonical `destination`, and a
positive integer-string `amountAtomic`. The merchant comes from the single concrete authenticated
scope. The first request returns `201`; an identical replay returns `200` and the original
withdrawal; the same key with another canonical body returns `409 IDEMPOTENCY_KEY_REUSED`.

Creation commits the withdrawal, available-balance check, balanced `WITHDRAWAL_FREEZE` journal,
and Outbox events in one PostgreSQL transaction under a merchant/asset lock. Insufficient or losing
concurrent requests return `409 INSUFFICIENT_AVAILABLE_BALANCE` without an orphan withdrawal or
freeze. Mainnet chain ID 1, disabled/unregistered assets, the zero address, and amounts above the
configured cap are rejected by deterministic policy.

`submit` and explicit `replace` require `OPS_OPERATOR`; create requires `MERCHANT_API`; reads use
`READ_FUNDS`. Submission builds only the standard ERC20 `transfer` from persisted withdrawal data
and delegates nonce reservation, EIP-1559 signing, broadcast recovery, and replacement attempts to
the shared transaction runtime. The default profile returns `503 CHAIN_SUBMISSION_DISABLED` before
changing withdrawal state. Replacement is manual, reuses the original nonce, must satisfy the
bounded fee policy, and preserves the prior attempt.

An explicit pre-broadcast/node rejection or definitive dropped/reverted transaction appends a
`WITHDRAWAL_RELEASE` journal. `BROADCAST_UNKNOWN` retains frozen funds and the persisted local hash;
it cannot release or create a second deduction. A successful receipt reaches `SETTLED` only after
the configured confirmation rule and appends `WITHDRAWAL_SETTLEMENT` (`MERCHANT_FROZEN` to
`ASSET_CLEARING`). If the settled receipt is orphaned, a `WITHDRAWAL_REORG_RESTORE` journal returns
clearing to frozen and the withdrawal enters `RECONCILIATION_REQUIRED` with one linked case.

Withdrawal responses expose journal IDs, operation ID, transaction/receipt evidence, append-only
timeline, and reconciliation link. The operations endpoint exposes attempts and replacement links
but never raw signed bytes or private key material. Cross-tenant resources use the same
`404 RESOURCE_NOT_FOUND` behavior as absent resources.

## Withdrawal error codes

| Situation | HTTP status | Error code |
| --- | --- | --- |
| Invalid field, disabled asset/mainnet/zero destination, or policy cap | 400 | stable policy code or `INVALID_REQUEST` |
| No authenticated principal | 401 | `UNAUTHENTICATED` |
| Withdrawal outside scope or absent | 404 | `RESOURCE_NOT_FOUND` |
| Same idempotency key with another canonical request | 409 | `IDEMPOTENCY_KEY_REUSED` |
| Insufficient available balance | 409 | `INSUFFICIENT_AVAILABLE_BALANCE` |
| Illegal withdrawal lifecycle operation | 409 | `INVALID_WITHDRAWAL_STATE` |
| Chain submission disabled or unavailable | 503 | `CHAIN_SUBMISSION_DISABLED` or gateway code |

## Approval-gated safe ERC20 action (plan 23)

```http
POST /api/v1/safe-actions/erc20-transfers
GET /api/v1/safe-actions/erc20-transfers/{actionId}
POST /api/v1/safe-actions/erc20-transfers/{actionId}/approval
POST /api/v1/safe-actions/erc20-transfers/{actionId}/execution
Authorization: Bearer <credential>
Idempotency-Key: safe-action-create-key-00001
```

Creation accepts only `chainId`, `signerAddress`, `tokenAddress`, `recipient`, and positive
integer-string `amountAtomic`. It requires `OPS_OPERATOR`; approval requires a distinct
`APPROVER`; execution requires `OPS_OPERATOR`. The feature and outgoing transaction gateway are
both disabled by default. Mainnet, non-local/testnet profiles, non-allow-listed addresses/tokens,
single or cumulative cap violations, and the kill switch fail before signing.

Creation freezes a normal withdrawal, reserves the durable nonce, persists the exact unsigned
ERC20 transfer, and records pinned-block `eth_call` evidence without signing. It returns a
64-character `approvalPayloadHash`. Approval accepts only that digest:

```json
{"approvalPayloadHash":"<digest returned by the pending action>"}
```

The digest binds action/operation IDs, chain, signer, token target, recipient, amount, calldata,
nonce, gas/fees, expiry, policy version, and unsigned-payload hash. Execution accepts no body. The
signer gate recomputes all evidence and atomically consumes a PostgreSQL execution lease before the
withdrawal runtime can sign. An identical completed execution replay returns stored evidence;
concurrent requests cannot create a second operation. Ordinary withdrawal submit/replacement
routes reject safe-action operations.

The response includes draft, exact unsigned transaction, simulation block/result, approval and
execution identity, transaction hash/outcome, and timestamps. It never exposes a private key or raw
signed bytes. See [the safe-action security guide](safe-erc20-agent.md) for configuration and
reference-implementation limitations.

| Situation | HTTP status | Error code |
| --- | --- | --- |
| Feature disabled | 400 | `SAFE_ACTION_DISABLED` |
| Kill switch active | 400 | `SAFE_ACTION_KILL_SWITCH` |
| Mainnet/profile/allow-list/cap violation | 400 | deterministic policy code |
| Wrong role or merchant scope | 404 | `RESOURCE_NOT_FOUND` |
| Idempotency key reused with another draft | 409 | `IDEMPOTENCY_KEY_REUSED` |
| Approval hash mismatch or invalid request | 400 | `INVALID_REQUEST` |
| Approval/execution lifecycle conflict or expiry | 409 | `INVALID_SAFE_ACTION_STATE` |
| Ordinary withdrawal route attempts to bypass approval | 409 | `SAFE_ACTION_APPROVAL_REQUIRED` |
| Chain simulation/submission unavailable | 503 | gateway code |

## Listing and reconciliation (plans 06/07)

```http
GET /api/v1/payments
GET /api/v1/payments/{paymentId}/reconciliation-case
POST /api/v1/payments/{paymentId}/reconcile
GET /api/v1/reconciliation-cases
GET /api/v1/reconciliation-cases/{caseId}
POST /api/v1/reconciliation-cases/{caseId}/actions
Authorization: Bearer <credential>
```

- `GET /api/v1/payments` returns the merchant-scoped payment list, newest first.
- `POST .../reconcile` idempotently opens the single reconciliation case for a payment; it never retries or moves an asset. Opening requires `OPS_OPERATOR` (or admin); reads require a payment-reader role.
- `GET .../reconciliation-case` returns the open case or `404 RESOURCE_NOT_FOUND`.
- `POST .../actions` accepts `{"action": "ACKNOWLEDGED|INVESTIGATING|RESOLVED|ESCALATED", "note": "..."}`; illegal lifecycle moves return `409 INVALID_RECONCILIATION_TRANSITION`.

## Operations copilot (plan 08)

```http
POST /api/v1/operations/copilot/query
Authorization: Bearer <credential>
```

```json
{
  "conversationId": "conversation-001",
  "question": "What is the status of payment <uuid>?"
}
```

The copilot answers only with the structured contract `summary`, `facts`, `inference`,
`recommendedAction`, `citations`, `requiresHumanApproval`, plus `conversationId` and `traceId`.
It calls only the allow-listed read-only tools (`get_payment_status`, `get_transaction_timeline`,
`decode_calldata`, `get_reconciliation_case`, `search_runbook`) under the caller's role and merchant
scope. Without evidence it answers "Insufficient evidence to judge"; dangerous or injection-style
requests are refused with `requiresHumanApproval: true`. The default offline path writes to an
in-memory `AgentAuditStore`; the `postgres` profile writes `agent_audit_log` with merchant,
provider/model, prompt version, SHA-256 question digest, tool names, retrieval references, provider
token counts when available, outcome, latency, and trace ID. It does not store full prompts or
credentials. Copilot principals require one concrete merchant scope and a role from the agent-tool
role set.

## General approval records (plans 09/20)

`GET /api/v1/approval-requests` and `GET /api/v1/approval-requests/{approvalId}` return
merchant-scoped records. `POST .../{approvalId}/approve|reject` records an `APPROVER` decision; it
does not execute a payment, withdrawal, signature, or broadcast.

Every record includes `requestedAt` and `expiresAt`. The default TTL is 15 minutes and can be
configured at deployment. A decision at or after `expiresAt` is rejected after the record first
transitions to `EXPIRED`. Reads and new requests perform lazy expiry, while a bounded scheduled
sweep catches otherwise idle rows. All terminal transitions are pending-only atomic updates, so a
concurrent approve, reject, cancel, or expiry can have only one winner.

## Read-only MCP adapter (plan 22)

```http
POST|GET|DELETE /mcp
Authorization: Bearer <local-demo-credential>
MCP-Protocol-Version: 2025-11-25
```

The endpoint uses MCP `2025-11-25` over Streamable HTTP and is registered only by the `local`
profile when `sentinelpay.mcp.enabled=true`. Protocol initialization occurs before normal tool
calls; clients use the session and headers required by the MCP transport.

`tools/list` returns exactly `get_payment_status`, `get_reconciliation_case`,
`get_transaction_timeline`, and `search_runbook`. Each declaration has strict JSON Schema 2020-12
input/output objects and `readOnlyHint=true`, `destructiveHint=false`, `idempotentHint=true`, and
`openWorldHint=false`. Unknown fields and malformed or over-limit values fail validation. Timeline
and reconciliation pages are capped at 50 records, runbook results at 10, and serialized tool
results at 65,536 characters.

Authentication and merchant scope come from the existing HTTP bearer filter, never from tool
arguments. Cross-tenant resource IDs receive the same not-found result as absent IDs. Tool
descriptions and returned strings are untrusted evidence and cannot expand the allow-list. Every
dispatched invocation records a bounded audit row with an argument digest; if audit persistence fails, the
business result is withheld. See the [MCP security and usage guide](mcp-readonly-adapter.md).
