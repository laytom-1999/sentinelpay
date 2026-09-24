# SentinelPay architecture

SentinelPay is a modular-monolith reference implementation for reliable, testnet-only EVM
payments and ERC20 asset flows. The application owns payment intent state, chain evidence,
deposit and withdrawal finality, balanced ledger journals, reconciliation, operator access, and an
evidence-only AI copilot. It never treats transaction submission as finality.

## Runtime view

```mermaid
flowchart LR
    UI["Next.js operations console"] --> API["Spring Boot API"]
    API --> PG[(PostgreSQL)]
    API --> RPC["Anvil or public testnet RPC"]
    API --> RP["Redpanda"]
    API --> OTLP["Tempo OTLP"]
    API --> LLM["Spring AI provider (opt-in)"]
    MCPClient["Local MCP client"] --> API
    Prom["Prometheus"] --> API
    Grafana --> Prom
    Grafana --> Tempo
    Deploy["Foundry deploy script"] --> RPC
    RPC --> Contracts["MockUSDC + MockDAI + PaymentRouter"]
```

The local Compose environment exposes PostgreSQL, Redpanda, Anvil, Prometheus, Tempo, and
Grafana. PostgreSQL uses the pgvector image so the same database owns payment state, durable Agent
audit/approval records, and merchant-filtered knowledge chunks in the `postgres` profile. The
provider remains opt-in; default CI uses mock/hashing/in-memory adapters. Redis is not part of the
runtime or local infrastructure because there is no Redis business contract; payment idempotency is
enforced transactionally in PostgreSQL.

## Module boundaries

```mermaid
flowchart TD
    App["app: HTTP, auth, scheduling, wiring"] --> Agent["agent: RAG, tools, approval, audit"]
    App --> MCP["mcp-adapter: fixed protocol and schemas"]
    MCP --> Agent
    App --> Recon["reconciliation: cases and rules"]
    App --> Payment["payment: application services and outbox"]
    App --> Chain["chain: RPC, transaction, indexer"]
    App --> Funds["funds: ERC20 deposits, withdrawals, and balanced ledger"]
    Agent --> Recon
    Agent --> Payment
    Agent --> Chain
    Recon --> Payment
    Funds --> Payment
    Funds --> Chain
    Funds --> Recon
    Funds --> Domain
    Payment --> Domain["domain: payment state, values, access, events"]
    Chain --> Domain
    IT["integration-tests"] --> App
```

Dependencies point toward the domain. Controllers do not construct chain transactions from
caller-provided overrides; submission reads the persisted intent. Merchant scope is derived from
the authenticated principal rather than request data.

The optional `mcp-adapter` contains only protocol contracts and an Agent-tool bridge. Application
wiring supplies the same four read-only facades used by the copilot; the adapter has no repository
port and the internal Spring AI path does not call MCP over HTTP.

HTTP identity has two mutually exclusive adapters: deterministic fingerprints in `local`, and
issuer/audience-validated Spring Security Resource Server JWTs in `oauth2-jwt`. Both map into the
same `ActorPrincipal`, leaving RBAC and merchant isolation in application services. The repository
does not provide an identity provider or IAM administration plane.

## Payment and evidence lifecycle

```mermaid
sequenceDiagram
    participant Client
    participant API
    participant DB as PostgreSQL
    participant Chain as EVM RPC
    participant Worker
    participant Bus as Redpanda

    Client->>API: POST /payments + Idempotency-Key
    API->>DB: payment + CREATED timeline + outbox (one transaction)
    API-->>Client: 201, or 200 for an identical replay
    Client->>API: POST /payments/{id}/submit
    API->>DB: approval operation + durable nonce + PREPARED
    API->>DB: signed bytes/local hash + SIGNED
    API->>Chain: exact signed approval bytes
    Chain-->>API: accepted, rejected, or unknown result
    API->>DB: approval attempt result
    API->>DB: payment operation + next durable nonce + PREPARED/SIGNED
    API->>Chain: exact signed payment bytes
    API->>DB: SUBMITTED or BROADCAST_UNKNOWN + outbox
    Worker->>Chain: receipt, block and confirmation queries
    Worker->>DB: RECEIPT_OBSERVED -> CONFIRMED -> FINALIZED
    Worker->>Bus: publish claimed outbox rows
    Bus-->>Worker: at-least-once lifecycle events
    Worker->>DB: processed-event ledger and ordered projection
```

The timeline is append-only. PostgreSQL unique constraints and transactional writes protect
merchant-scoped idempotency and the outbox. The transaction runtime separately persists stable
business operations, append-only replacement attempts, and row-locked nonce reservations before
external side effects. A primary/secondary RPC pair may fail over reads; writes may fail over only
with identical signed bytes. Unknown broadcast results retain the same nonce and local hash for
recovery instead of being converted to ordinary submission failure.

Consumers tolerate duplicate events through a processed-event ledger and reject stale aggregate
versions. Receipt tracking uses confirmation count as the finality rule, records optional RPC
`safe`/`finalized` tag evidence when supported, and updates the winning attempt. The indexer persists
canonical block continuity and retains orphan evidence when a parent-hash break triggers a rewind.

## ERC20 deposit and ledger lifecycle

```mermaid
sequenceDiagram
    participant RPC as EVM RPC
    participant Indexer
    participant Funds
    participant DB as PostgreSQL
    participant Bus as Redpanda

    Indexer->>RPC: bounded Transfer topic query per allow-listed token
    Indexer->>Funds: transfer to registered deposit address
    Funds->>DB: DETECTED/CONFIRMING deposit + outbox
    Note over Funds,DB: available remains unchanged before finality
    Funds->>DB: balanced DEPOSIT_CREDIT journal + CREDITED + outbox
    Funds->>Bus: deposit/ledger events after commit
    Indexer->>Funds: canonical branch lost on reorg
    Funds->>DB: append DEPOSIT_REVERSAL referencing original journal
```

The `funds` module uses fixed `(chainId, tokenAddress, decimals, symbol)` and
`(merchant, walletReference, chainId, address)` registries. It does not discover tokens or derive
addresses. Every journal is single-asset and debit/credit balanced; PostgreSQL validates those
invariants at commit. Merchant available/frozen balances are projections over immutable entries,
not mutable balance rows. Duplicate logs and restarted workers converge through the chain event key,
deposit business key, row lock, and journal business key.

## ERC20 withdrawal lifecycle

```mermaid
sequenceDiagram
    participant Merchant
    participant API
    participant DB as PostgreSQL
    participant Runtime as Transaction runtime
    participant RPC as EVM RPC
    participant Worker

    Merchant->>API: POST /withdrawals + Idempotency-Key
    API->>DB: withdrawal + available to frozen journal + outbox
    Note over API,DB: one merchant/asset balance lock; replay does not freeze twice
    Merchant->>API: POST /withdrawals/{id}/submit (operator role)
    API->>Runtime: stable ERC20_TRANSFER operation
    Runtime->>DB: durable nonce + prepared/signed attempt
    Runtime->>RPC: exact signed bytes
    RPC-->>Runtime: accepted, rejected, or unknown
    Note over DB,Runtime: unknown retains frozen and the local hash
    Worker->>RPC: receipt and latest block
    Worker->>DB: frozen to clearing settlement journal after finality
    RPC-->>Worker: canonical receipt later orphaned
    Worker->>DB: clearing to frozen restore journal + reconciliation case
```

Withdrawal creation, the available-balance check, the `WITHDRAWAL_FREEZE` journal, state, and
Outbox rows commit atomically. Submission reuses the Plan 17 operation/attempt/nonce runtime; it
does not own a second nonce allocator or broadcast retry loop. A deterministic pre-broadcast or
node rejection appends `WITHDRAWAL_RELEASE`. An ambiguous broadcast never releases funds. A
successful finalized receipt appends `WITHDRAWAL_SETTLEMENT`; an orphaned settled receipt appends
`WITHDRAWAL_REORG_RESTORE` and keeps funds frozen pending human reconciliation. Historical entries
and attempts are never overwritten.

## Approval-gated safe ERC20 action

The dedicated safe-action API is separate from the general Agent tool registry. It accepts only a
strict `ERC20_TRANSFER` draft, applies merchant/asset/address normalization and deterministic
local/testnet policy, freezes the withdrawal amount, reserves the durable nonce, builds the exact
unsigned payload, and records pinned-block `eth_call` evidence. A distinct human role approves a
digest over every execution field. The signer gate re-evaluates policy and that digest immediately
before acquiring a PostgreSQL one-time execution lease and entering the existing withdrawal
runtime. Concurrent/restarted callers converge on the same operation and persisted attempt; no
caller can provide calldata, nonce, fees, key material, raw signed bytes, or replacement values.

## Failure and safety boundaries

- Receipt absence, revert, reorg, or evidence mismatch can open one auditable reconciliation case.
- `BROADCAST_UNKNOWN` permits hash lookup and exact-byte recovery only; it never authorizes a new
  nonce, a new signature, or automatic fee replacement.
- Withdrawal unknown results remain frozen. Only deterministic rejection, reverted receipt, or a
  definitive dropped-transaction check may release; settled reorgs restore clearing to frozen.
- Reconciliation actions are human-authored state transitions; they cannot retry or move assets.
- The copilot can call only schema-validated, role-checked, read-only tools. Its response separates
  facts from inference and includes citations and a trace ID.
- The local MCP endpoint exposes a smaller four-tool subset with fixed input/output schemas,
  loopback `Host`/`Origin` validation, bounded pages/results, request-derived identity, and
  fail-closed audit. It has no approval mutation or asset-execution capability.
- A general approval records a time-bounded decision for a controlled follow-up. Lazy expiry and a
  bounded scheduler use the same pending-only terminal transition; approval never executes a transfer.
- Default configuration disables outgoing transactions. Local and public-testnet modes are explicit
  and mutually exclusive. Mainnet and custody are out of scope.

See [ADR 0001](./adr/0001-modular-monolith.md), the [threat model](./threat-model.md),
[agent safety](./agent-safety.md), [signing boundary](./signing-boundary.md), and
[runbook](./runbook.md) for the decisions behind these boundaries. The
[capstone evidence map](./capstone-evidence.md) links each major flow and failure invariant to its
executable test, while the [clean-room report](./clean-room-report.md) records release reproducibility.

## Local ports

| Component | Endpoint | Purpose |
| --- | --- | --- |
| API | `http://localhost:8080` | payment, operations, approval, health, and metrics APIs |
| MCP | `http://127.0.0.1:8080/mcp` | local-only MCP 2025-11-25 Streamable HTTP read tools |
| Frontend | `http://localhost:3001` | local operations console |
| PostgreSQL | `localhost:5432` | payment, transaction, funds ledger, event, and reconciliation persistence |
| Redpanda | `localhost:19092` | outbox and lifecycle event transport |
| Anvil | `http://localhost:8545` | deterministic EVM chain, chain ID `31337` |
| Prometheus | `http://localhost:9090` | metric collection |
| Tempo | `http://localhost:3200` | trace storage and query |
| Grafana | `http://localhost:3000` | dashboards and trace exploration |

The backend CORS allow-list names the documented console origin `http://localhost:3001`; Grafana
retains port 3000. MVC preflight tests and a real-browser walkthrough cover this local integration
contract; see the [verification report](./test-report.md).

The contract deploy script reads a local Anvil key only at process runtime and writes public
contract and demo-account addresses to `contracts/deployments/local.json`.
