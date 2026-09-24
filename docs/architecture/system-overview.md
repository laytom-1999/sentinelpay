# System overview

SentinelPay is a production-oriented reference implementation for reliable EVM payment operations.
It brings payment intent, durable transaction submission, ERC20 funds accounting, chain recovery,
operator evidence, and safety-bounded AI assistance into one inspectable system. The repository is
designed for local Anvil and public-testnet demonstration; it is not a custody product and is not
configured for mainnet use.

## Runtime architecture

```mermaid
flowchart LR
    Merchant["Merchant API client"] --> API["Spring Boot application"]
    Operator["Next.js operations console"] --> API
    MCPClient["Local MCP client"] --> MCP["Read-only MCP adapter"]
    MCP --> AgentTools["Bounded Agent tool facades"]
    API --> Payment["Payment orchestration"]
    API --> Funds["Deposit, withdrawal, ledger"]
    API --> Agent["Copilot and safe-action services"]
    Payment --> Chain["EVM gateway and indexer"]
    Funds --> Chain
    Agent --> AgentTools
    Payment --> DB[("PostgreSQL + pgvector")]
    Funds --> DB
    Agent --> DB
    Payment --> Bus["Redpanda"]
    Chain --> RPC["Anvil or testnet RPC"]
    API --> Telemetry["Metrics and OTLP traces"]
    Telemetry --> Prometheus["Prometheus"]
    Telemetry --> Tempo["Tempo"]
    Prometheus --> Grafana["Grafana"]
    Tempo --> Grafana
```

## Backend modules

The Java 21 backend is a Maven modular monolith. Module boundaries keep domain rules separate from
runtime adapters while retaining a single deployable Spring Boot application.

| Module | Responsibility |
| --- | --- |
| `domain` | IDs, money/address value objects, payment state, access principals and authorization rules |
| `payment` | Payment orchestration, idempotency, timeline, Outbox, transaction evidence persistence |
| `chain` | RPC gateway, signing, nonce/attempt runtime, safe-range indexer, canonical-chain tracking |
| `funds` | Asset and deposit-address registries, deposits, ledger, balances, withdrawals |
| `reconciliation` | Merchant-scoped cases and append-only operator actions |
| `agent` | Copilot, retrieval, bounded tools, audits, approvals, deterministic safe action |
| `mcp-adapter` | Local, fixed-revision, read-only MCP projection of four Agent facades |
| `app` | HTTP controllers, Spring wiring, profiles, schedulers, security and telemetry |
| `integration-tests` | PostgreSQL, Redpanda and Anvil end-to-end verification |

Dependencies point inward toward domain contracts. Infrastructure implementations are wired by
`app`; the core services do not depend on HTTP controllers or the frontend.

## Data and event boundaries

PostgreSQL is the durable source for payment idempotency, state timelines, Outbox delivery state,
chain cursors, transaction operations and attempts, ledger journals, balances, reconciliation,
knowledge chunks, Agent audit, approvals, and safe-action leases. Flyway migrations `V1` through
`V11` define those schemas across the `payment`, `funds`, and `agent` modules.

Payment creation and its Outbox record share one database transaction. Redpanda delivery is
at-least-once: the publisher claims durable rows and marks them published only after broker success;
consumers deduplicate by event ID and enforce aggregate sequence order. Messaging is disabled by
default and enabled by the PostgreSQL runtime profile used by the local stack.

## EVM boundary

`PaymentRouter.sol` performs a pre-approved ERC20 `transferFrom`; it does not custody funds, swap
tokens, charge fees, upgrade itself, or implement withdrawals. `MockUSDC.sol` and `MockDAI.sol` are
test assets. The Java chain adapter constructs EIP-1559 transactions, simulates relevant calls,
signs locally only in explicitly enabled local/testnet profiles, persists signed bytes before
broadcast, and can fail over between one primary and one secondary RPC endpoint.

## User interfaces

The Next.js console exposes payment lists and detail timelines plus a reconciliation view. It is an
operations surface, not a wallet. The API remains the authorization and tenant boundary; the UI's
local role picker only selects deterministic demo credentials.

## AI and interoperability boundaries

The copilot retrieves runbook evidence and invokes a fixed tool registry. Its information tools are
read-only; the only registry mutation creates a pending human approval record and cannot move an
asset. A separate deterministic ERC20 safe-action API can reach signing only after policy checks,
simulation, approval of an exact payload, and an independent signer gate.

The MCP adapter is local-only and exposes exactly four read-only tools. It is not part of transaction
execution and provides no signing, broadcast, approval mutation, arbitrary command, SQL, filesystem,
or HTTP capability.

## Operational boundary

Micrometer observations produce OpenTelemetry traces and Prometheus metrics, with local Tempo and
Grafana services for inspection. These components provide evidence and diagnostics; the repository
does not claim a hosted SLO, alerting service, or production deployment.

## Further reading

- [Payment flow](payment-flow.md)
- [Transaction reliability](transaction-reliability.md)
- [Financial ledger](financial-ledger.md)
- [Safe Agent execution](../security/safe-agent-execution.md)
- [Security model](../security/security-model.md)
