# Read-only MCP adapter

SentinelPay provides a local-only MCP server for bounded operational evidence. It is an optional
Agent-backend interoperability adapter, not part of the Web3 execution path.

## Fixed contract

| Item | Value |
| --- | --- |
| MCP specification | `2025-11-25` |
| Official Java SDK | `2.0.0` |
| Transport | Streamable HTTP |
| Endpoint | `http://127.0.0.1:8080/mcp` |
| Spring activation | `local` profile and `sentinelpay.mcp.enabled=true` |
| Authentication | the same local bearer identity used by REST |
| Tool timeout | 2 seconds |
| Serialized result cap | 65,536 characters |

The server advertises only the `tools` capability. It does not advertise resources, prompts,
sampling, logging, or completion capabilities.

## Tool allow-list

| Tool | Input | Bound |
| --- | --- | --- |
| `get_payment_status` | `paymentId` | one merchant-scoped payment |
| `get_transaction_timeline` | `paymentId`, optional `offset`/`limit` | offset ≤ 10,000; 1–50 rows |
| `get_reconciliation_case` | `paymentId`, optional `actionOffset`/`actionLimit` | offset ≤ 10,000; 1–50 actions |
| `search_runbook` | `query`, optional `limit` | query ≤ 500 characters; 1–10 excerpts |

All inputs and successful outputs use strict JSON Schema 2020-12 with
`additionalProperties: false`. Missing identity, bad types, unknown fields, invalid UUIDs, and
over-limit values fail closed. A resource owned by another merchant is indistinguishable from a
missing resource.

## Local use

Start the normal local backend as documented in the demo quickstart. The generated `local` profile
enables MCP and binds the HTTP server to `127.0.0.1`; use a standard Streamable HTTP MCP client with
the endpoint above and an `Authorization: Bearer <local-demo-credential>` header. The exact demo
credentials remain in the local quickstart rather than this protocol document.

Clients must negotiate `2025-11-25`. An SDK or revision upgrade is an explicit code and contract
change, not automatic compatibility.

## Security boundary

- The HTTP filter authenticates the request before the MCP transport derives `ActorPrincipal` and
  trace context. Neither value is accepted from tool arguments.
- The adapter invokes the existing Agent tool facades. The MCP module owns no repository and no
  duplicate payment, ledger, authorization, or reconciliation logic.
- Every dispatched tool invocation records merchant, actor, client, tool, outcome, duration, trace, retrieval
  references, and a SHA-256 digest of arguments. Raw arguments and bearer credentials are not
  persisted. If audit persistence fails, the result is not returned.
- Tool descriptions, operator notes, queries, and returned excerpts are untrusted evidence. They
  cannot change policy or expand the immutable four-tool allow-list.
- There is no signer, broadcaster, approval mutation, safe-action execution, generic RPC/HTTP/SQL,
  shell, or filesystem tool. MCP never holds a private key and cannot move assets.
- Loopback binding plus `Host`/`Origin` validation is defense in depth for a development endpoint;
  this repository makes no public or production deployment claim.

Spring AI continues to call the same facades in-process. Removing `mcp-adapter` and its application
wiring does not change the core payment, funds, reconciliation, or copilot runtime.
