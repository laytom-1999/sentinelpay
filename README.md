# SentinelPay

> A production-oriented Web3 payment and secure asset execution platform built with Java and
> Spring Boot.

SentinelPay V1 is an inspectable reference implementation for reliable EVM payments, funds
accounting, operational recovery, and constrained AI-assisted asset execution. It combines a Java
modular monolith, PostgreSQL-backed state, Web3j, Solidity contracts, an operations console, and
evidence-oriented Agent and MCP interfaces.

> **Safety boundary:** the repository is designed for local Anvil and optional public-testnet use
> with simulated assets. It is not a custody product, mainnet deployment guide, or claim of
> production operation.

## Why SentinelPay

An on-chain transaction is not a single request-response operation. A reliable payment system must
handle conditions that ordinary CRUD applications rarely model:

- an RPC submission may return an unknown result;
- nonces must remain consistent across retries and replacements;
- a receipt still needs confirmations and finality;
- a chain reorganization can invalidate previously observed evidence;
- deposits and withdrawals need balanced accounting, freezing, settlement, and reversal;
- reconciliation must preserve uncertainty instead of hiding it;
- an LLM must not receive unrestricted authority to move assets.

SentinelPay turns these concerns into explicit domain states, durable evidence, deterministic
policies, tests, and operator-facing documentation.

## Core Capabilities

| Area | Implemented capabilities |
| --- | --- |
| Payments | Merchant-scoped idempotency, payment lifecycle, timeline, Outbox and Inbox processing |
| Transactions | Durable operation/attempt records, nonce reservation, exact rebroadcast, replacement, receipt, confirmation and finality |
| Chain recovery | Canonical block tracking, safe indexing, reorg rollback/replay and bounded RPC failover |
| Funds | Allow-listed ERC20 deposits, withdrawals, balanced journals, available/frozen balances, settlement and reversal |
| Operations | Reconciliation cases, audited human actions, metrics, traces, dashboards and fault drills |
| Access control | Bearer authentication, RBAC, merchant scope and tenant non-disclosure |
| AI Agent | Spring AI adapter, evidence-only RAG, pgvector, read-only tools, citations and prompt-injection defenses |
| Safe execution | ERC20 policy, pinned simulation, exact-payload approval, signer gate and one-time execution lease |
| MCP | Local-only Streamable HTTP adapter exposing four bounded read-only tools |

## Architecture

```mermaid
flowchart LR
    Console["Next.js operations console"] --> App["Spring Boot application"]
    Client["API clients"] --> App
    McpClient["Local MCP client"] --> App

    App --> Payment["Payment and reconciliation"]
    App --> Chain["Chain gateway and indexer"]
    App --> Funds["Ledger, deposits and withdrawals"]
    App --> Agent["Agent, RAG and safe execution"]

    Payment --> Postgres[("PostgreSQL / pgvector")]
    Funds --> Postgres
    Agent --> Postgres
    Payment --> Redpanda["Redpanda / Kafka API"]
    Chain --> Evm["Anvil or public-testnet EVM"]
    App --> Telemetry["OpenTelemetry and Prometheus"]
    Grafana["Grafana"] --> Telemetry
```

The backend is a modular monolith. Domain types and authorization contracts remain independent of
adapters, while payment, chain, funds, reconciliation, Agent, MCP, and application wiring have
separate Maven modules.

| Backend module | Responsibility |
| --- | --- |
| `domain` | Shared values, identities, roles and domain contracts |
| `payment` | Payment lifecycle, idempotency, timeline and event delivery |
| `chain` | Web3j gateway, transaction execution, indexing, receipts and reorg handling |
| `funds` | Ledger, asset registry, deposits, withdrawals and settlement |
| `reconciliation` | Audited cases and operator actions |
| `agent` | RAG, tools, evaluation, approvals and safe-action policy |
| `mcp-adapter` | Local read-only MCP protocol boundary |
| `app` | Spring Boot configuration, security and HTTP APIs |
| `integration-tests` | PostgreSQL, Redpanda and Anvil integration suites |

See the [architecture index](docs/architecture/README.md) for the detailed system flows.

## Key Engineering Problems

### Transaction reliability

Transaction intent is separated from individual submission attempts. SentinelPay reserves a nonce,
persists exact signed bytes before broadcast, records uncertain RPC outcomes, and permits recovery by
rebroadcasting the same bytes. A new attempt is created only through explicit replacement rules.
Receipt, confirmation, finality, timeout, revert, and reconciliation remain distinct states.

[Transaction reliability details](docs/architecture/transaction-reliability.md)

### Chain reorganization recovery

The indexer stores canonical block evidence and advances a durable cursor through safe ranges. Parent
hash mismatches trigger bounded common-ancestor recovery, replay, and domain-specific corrections for
payments, deposits, withdrawals, and ledger journals.

[Reorg recovery details](docs/architecture/reorg-recovery.md)

### Financial ledger and funds movement

Funds are represented with append-oriented journals and balanced entries. Deposits credit only after
finality. Withdrawals atomically move value from available to frozen balance, then settle, release,
or reverse through explicit journal types. Derived balances are never updated independently of their
accounting evidence.

[Ledger model](docs/architecture/financial-ledger.md) ·
[Deposit flow](docs/architecture/deposit-flow.md) ·
[Withdrawal flow](docs/architecture/withdrawal-flow.md)

### Safe AI Agent execution

The LLM does not directly hold unrestricted asset execution authority. Asset-moving intent crosses a
deterministic boundary:

```mermaid
flowchart LR
    Llm["LLM / Agent"] --> Intent["Untrusted intent"]
    Intent --> Policy["Deterministic policy"]
    Policy --> Simulation["Pinned-block simulation"]
    Simulation --> Approval["Exact-payload human approval"]
    Approval --> Gate["Independent signer gate"]
    Gate --> Lease["One-time execution lease"]
    Lease --> Execution["Controlled local/testnet execution"]
```

The safe-action path is separate from the general Agent tool registry and is disabled by default.

[Safe Agent execution](docs/security/safe-agent-execution.md) ·
[Security model](docs/security/security-model.md)

### MCP integration

The local MCP endpoint reuses existing authorization and read-only Agent facades. It exposes bounded
status, timeline, reconciliation, and runbook lookup tools. It cannot approve, sign, broadcast, or
invoke the safe-action workflow.

[MCP integration details](docs/architecture/mcp-integration.md)

## Technology Stack

Versions below are taken from the committed build and infrastructure configuration.

| Layer | Technology |
| --- | --- |
| Backend | Java 21, Spring Boot 3.5.16, Maven 3.9+ |
| EVM | Web3j 4.12.3, Solidity, Foundry 1.7.1 |
| Data | PostgreSQL 17, pgvector 0.8.1, Flyway |
| Events | Redpanda 24.3.17 using the Kafka API |
| AI | Spring AI 1.1.8, pgvector RAG, deterministic offline evaluation |
| MCP | MCP Java SDK 2.0.0, local Streamable HTTP transport |
| Observability | OpenTelemetry, Prometheus 3.3.0, Tempo 2.10.7, Grafana 11.6.0 |
| [Frontend](frontend/package-lock.json) | Next.js 16.5.3, React 19.2.8, TypeScript 5 |
| Infrastructure | Docker Compose, Testcontainers, k6 |
| Demo tooling | Remotion 4.0.507 |

Redis is intentionally not listed: V1 has no Redis-backed business adapter or runtime contract.

## Repository Structure

```text
backend/       Java modular monolith and integration tests
contracts/     Solidity contracts, Foundry tests and vendored dependencies
frontend/      Next.js operations console
demo-video/    Reproducible Remotion source for the Capstone presentation
docs/          Architecture, security, API, operations and verification documentation
infra/         PostgreSQL, Redpanda, Anvil and observability Compose stack
evals/         Deterministic Agent safety and quality cases
load-tests/    k6 workload and checked local-baseline evidence
scripts/       Bootstrap, verification, fault-injection and packaging entry points
```

## Quick Start

### Prerequisites

- JDK 21;
- Maven 3.9+ or the included Maven wrapper;
- Docker with Compose;
- Foundry (`forge` and `cast`);
- Node.js 22 and npm for the optional console;
- PowerShell for the provided bootstrap scripts.

From the repository root, start the six local infrastructure services, deploy test contracts, and
generate ignored local configuration:

```powershell
powershell -File scripts/bootstrap-demo.ps1
```

Start the backend in a second terminal:

```powershell
powershell -File scripts/run-app.ps1
```

Start the optional console in a third terminal. The dev server uses `http://localhost:3001`
to match the API's allowed origin and leave port `3000` for Grafana:

```powershell
cd frontend
npm ci
npm run dev
```

| Service | URL |
| --- | --- |
| Operations console | `http://localhost:3001` |
| API health | `http://localhost:8080/actuator/health` |
| Grafana | `http://localhost:3000` |
| Prometheus | `http://localhost:9090` |

Docker Compose provisions dependencies only; the backend and frontend run as separate local
processes. The standard quick path uses the deterministic `local` profile. Durable PostgreSQL,
messaging, indexing, external identity, and compatible AI-provider profiles are opt-in and documented
in the [local development guide](docs/guides/local-development.md).

## Testing

Run these checks from the repository root. The [CI workflow](.github/workflows/ci.yml) also
runs a separate offline Agent evaluation and inspects the k6 script.

```powershell
cd contracts
forge test
cd ..

powershell -File scripts/verify.ps1

cd frontend
npm ci
npm run lint
npm audit --audit-level=high
npm run build
```

The verification system includes unit tests, architecture tests, PostgreSQL/Redpanda/Anvil
Testcontainers suites, transaction-recovery and reorg tests, ledger and security tests, deterministic
Agent evaluations, MCP protocol tests, Foundry tests, and frontend lint/build gates. External AI
provider checks are optional and do not block the default deterministic CI path.

[Testing strategy and release gates](docs/guides/testing.md) ·
[Environment-qualified verification report](docs/test-report.md)

## Observability

SentinelPay emits business and RPC metrics through Micrometer, traces through OpenTelemetry, and
structured logs with trace correlation. The local stack provisions Prometheus, Tempo, and Grafana;
fault-injection scripts exercise RPC, finality, event-delivery, and reconciliation paths.

[Observability architecture](docs/architecture/observability.md) ·
[Operator runbook](docs/runbook.md)

## Security Model

- Outgoing transactions and safe actions are disabled unless explicitly configured.
- Local identities and Anvil accounts are deterministic development fixtures only.
- OAuth2/JWT validation is available as an opt-in Resource Server profile; the project does not
  issue identities.
- RBAC and merchant scope are enforced at application and tool boundaries.
- Missing and out-of-scope resources share non-disclosing behavior.
- The general Agent registry has no shell, filesystem, arbitrary SQL/HTTP, signing, or broadcast
  capability.
- Signing is reached only through controlled local/testnet paths and deterministic policy gates.

[Security documentation](docs/security/README.md) ·
[Threat model](docs/threat-model.md) ·
[Signing boundary](docs/signing-boundary.md)

## Documentation

| Topic | Entry point |
| --- | --- |
| Complete documentation | [Documentation index](docs/README.md) |
| System architecture | [Architecture index](docs/architecture/README.md) |
| Security | [Security index](docs/security/README.md) |
| Local development and testing | [Guide index](docs/guides/README.md) |
| API | [API contract](docs/api-contract.md) and [OpenAPI](docs/openapi.yaml) |
| Demo | [Quickstart](docs/demo/quickstart.md) and [operator script](docs/demo/demo-script.md) |
| Engineering evidence | [Capstone map](docs/capstone-evidence.md) and [clean-room report](docs/clean-room-report.md) |
| Performance | [Measured local baseline](docs/performance-report.md) |

Use the [Remotion instructions](demo-video/README.md) to render the captioned Capstone locally.
The [scene guide](docs/portfolio/demo-video-script.md) describes the walkthrough. The checkout
contains no MP4, and [GitHub Releases](https://github.com/laytom-1999/sentinelpay/releases)
currently has no video download.

## Project Status

Since [v1.0.0](https://github.com/laytom-1999/sentinelpay/tree/v1.0.0), maintenance has covered
[frontend dependencies](https://github.com/laytom-1999/sentinelpay/pull/1),
[the console port](https://github.com/laytom-1999/sentinelpay/pull/2),
[CI runtimes](https://github.com/laytom-1999/sentinelpay/pull/3), and
[RPC test timeouts](https://github.com/laytom-1999/sentinelpay/pull/4).
All five [CI jobs](https://github.com/laytom-1999/sentinelpay/actions/runs/52918542765) passed
on [`d11f7c6`](https://github.com/laytom-1999/sentinelpay/commit/d11f7c6ca60d2d4609d0ae0c0d58392712ea68b1).

SentinelPay V1 focuses on Web3 payments, transaction reliability, chain recovery, financial
accounting, reconciliation, operational evidence, and constrained AI-assisted asset execution.

The implementation is intended for local and public-testnet technical evaluation. Mainnet custody,
production SLOs, native-coin deposits, arbitrary asset execution, automated repricing, and trading
systems are outside this release.

## License

SentinelPay first-party source is licensed under the [Apache License 2.0](LICENSE), except for files
that carry an explicit SPDX license identifier; the existing SentinelPay Solidity files remain MIT
licensed. Vendored libraries, build tools, package dependencies, container images, and remote CI
actions retain their respective upstream licenses. See [NOTICE](NOTICE) and
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for attribution and license boundaries.
