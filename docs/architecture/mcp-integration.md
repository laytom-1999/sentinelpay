# MCP integration

SentinelPay provides a removable, local-only Model Context Protocol adapter for read access to a
small subset of the operations evidence. It does not participate in payment, withdrawal, signing,
or safe-action execution.

## Transport and activation

The adapter uses MCP revision `2025-11-25` over Streamable HTTP at `/mcp`. Spring registers the
endpoint only when the `local` profile is active and `sentinelpay.mcp.enabled=true`. Requests are
restricted to loopback host/origin expectations and use the same bearer-derived `ActorPrincipal` as
the application.

It is disabled in default configuration. The local development guide shows the explicit demo setup.

## Fixed tool surface

`ReadOnlyMcpConfiguration` constructs a dedicated `AgentToolRegistry` and requires exactly four
tools:

| Tool capability | Data returned |
| --- | --- |
| `get_payment_status` | Merchant-scoped payment state and bounded evidence |
| `get_transaction_timeline` | Append-only payment timeline entries |
| `get_reconciliation_case` | Merchant-scoped case and audited actions |
| `search_runbook` | Bounded knowledge-base matches and references |

The adapter reuses existing Agent facades rather than duplicating business queries. Strict JSON input
and output schemas, unknown-field rejection, result bounds, and read-only/destructive/idempotent/
open-world hints make the advertised surface explicit.

## Authority flow

```mermaid
flowchart LR
    Client["Local MCP client"] --> Transport["Streamable HTTP /mcp"]
    Transport --> Identity["Bearer-derived ActorPrincipal"]
    Identity --> Adapter["ReadOnlyMcpToolAdapter"]
    Adapter --> Registry["Dedicated four-tool registry"]
    Registry --> Auth["RBAC and merchant scope"]
    Auth --> Facade["Existing application read facade"]
    Facade --> Audit["Durable invocation audit"]
    Audit --> Client
```

Tool schema exposure is metadata, not authority. Every invocation still passes authenticated role
and tenant checks before lookup. A client cannot add a tool, select an arbitrary class/method, or
convert a read schema into a write operation.

## Bounds and failure behavior

Tool execution is bounded to two seconds, the protocol request to five seconds, and a serialized
response to 65,536 characters. Malformed or oversized input, an unknown tool, timeout, and tenant
violations fail closed. Each invocation is audited; if audit persistence fails, the business result
is withheld.

Protocol validation performed by the MCP SDK can reject malformed discovery or calls before adapter
dispatch. Application audit therefore covers dispatched invocations, while transport logs and
traces provide evidence for failures stopped earlier in the SDK.

## Explicit exclusions

The MCP surface has no tool to:

- create or decide approvals;
- draft or execute a safe action;
- reserve a nonce, sign, broadcast, replace, or retry a transaction;
- move ledger funds;
- execute a command, access files, issue SQL, or call arbitrary HTTP endpoints.

The separate [Safe Agent execution](../security/safe-agent-execution.md) workflow does not depend on
MCP. See [Agent runtime](agent-runtime.md) for the larger copilot registry.
