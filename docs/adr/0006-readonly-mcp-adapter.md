# ADR 0006: Fixed-revision read-only MCP adapter

- Status: Accepted
- Date: 2026-08-12

## Context

SentinelPay already exposes authenticated, merchant-scoped read capabilities through its Agent
tool facades. An MCP endpoint can demonstrate standards-based Agent interoperability, but it must
not become a second business implementation or a path into approval, signing, broadcasting, RPC,
SQL, HTTP, shell, or filesystem capabilities.

The stable MCP revision selected for this repository is
[2025-11-25](https://modelcontextprotocol.io/specification/2025-11-25). The official Java SDK
[2.0.0](https://github.com/modelcontextprotocol/java-sdk/releases/tag/v2.0.0) implements that
revision and provides a Servlet-based Streamable HTTP server transport. The newer 2026-07-28
revision was still an RC/draft when this decision was made and is deliberately not claimed.

## Decision

1. Pin the protocol contract to MCP `2025-11-25`, Streamable HTTP, and the official Java SDK
   `2.0.0`. Contract tests negotiate that exact revision.
2. Keep MCP in the removable `mcp-adapter` module. It depends on the existing `agent` facades and
   `domain` identity types; it owns no repository or payment/funds/reconciliation rule.
3. Expose exactly four tools: `get_payment_status`, `get_reconciliation_case`,
   `get_transaction_timeline`, and `search_runbook`. The general Agent's decode and approval tools,
   and every execution-oriented capability, remain absent.
4. Use strict JSON Schema 2020-12 input and output contracts with unknown fields rejected. Timeline
   and case pages are capped at 50 rows, runbook results at 10, offsets at 10,000, queries at 500
   characters, serialized results at 65,536 characters, and tool execution at two seconds.
5. Derive `ActorPrincipal` and trace ID only from the authenticated HTTP request. Tool arguments
   cannot select a tenant or identity. Every completed invocation is audited with an argument
   digest rather than raw arguments; if audit persistence fails, the business result is withheld.
6. Register the endpoint only in the `local` Spring profile when `sentinelpay.mcp.enabled=true`.
   Bind the bundled local profile to loopback and validate loopback `Host` and `Origin` values.
7. Keep Spring AI's internal Agent path direct-to-facade. It does not make a network call through
   MCP, so MCP removal cannot break payment, funds, reconciliation, or the existing copilot.

## Consequences

- A standard MCP client can discover and call bounded operational evidence at `/mcp` locally.
- Returned descriptions, queries, notes, and runbook excerpts remain untrusted data. They cannot
  add tools or alter authorization and policy.
- SDK or protocol upgrades require an explicit ADR, schema review, and compatibility-test change;
  there is no claim of automatic compatibility with every MCP revision.
- This adapter is development evidence, not a public production MCP deployment or an asset-control
  plane.

## Rejected alternatives

- Exposing the safe-action or approval APIs: would turn an interoperability demo into an asset
  execution surface.
- Generic RPC/HTTP/SQL/shell/filesystem tools: too broad to secure with the project's bounded
  allow-list model.
- Routing the internal Spring AI copilot through localhost MCP: adds a network hop and couples core
  behavior to an optional adapter without improving authorization.
- Upgrading the Spring AI stack only to obtain MCP transport: unnecessary compatibility and scope
  risk because the official Java SDK integrates directly with the existing Servlet runtime.
