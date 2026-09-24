# Testing strategy

SentinelPay verifies domain invariants at module level and uses disposable PostgreSQL, Redpanda, and
Anvil environments for adapter and end-to-end evidence. The repository does not publish or infer a
code-coverage percentage.

## Test layers

| Layer | What it verifies | Representative location |
| --- | --- | --- |
| Domain/unit | State transitions, value invariants, authorization, deterministic policies | `backend/*/src/test` |
| Persistence integration | Flyway schemas, uniqueness, locks, balanced journals, durable attempts | `backend/integration-tests/src/test` |
| EVM integration | Contract calls, transaction recovery, deposits, withdrawals, reorg behavior | Anvil Testcontainers tests |
| Messaging integration | Outbox restart recovery, Redpanda delivery, deduplication and ordering | Redpanda/PostgreSQL tests |
| Security | RBAC, tenant isolation, JWT profile, safe-action tampering/concurrency, MCP boundary | `agent`, `app`, `mcp-adapter` tests |
| Agent evaluation | Grounding, refusal, prompt injection, tools, citations, malformed input | `AgentEvaluationTest` |
| Contract | Solidity behavior and revert paths | `contracts/test` with Foundry |
| Frontend | Static lint, TypeScript/Next.js production build | `frontend` scripts |

## Java verification

From `backend`:

```powershell
../mvnw.cmd -B verify
```

The reactor includes `domain`, `payment`, `chain`, `funds`, `reconciliation`, `agent`,
`mcp-adapter`, `app`, and `integration-tests`. Integration tests use Testcontainers where Docker is
available. A fresh checkout must build the Foundry bytecode first because Anvil tests consume ignored
contract artifacts.

Representative reliability coverage includes:

- payment idempotency and state/timeline transitions;
- transaction crash recovery, nonce concurrency, exact rebroadcast, replacement, and RPC failover;
- safe-range scanning, canonical-block reorgs, and idempotent event replay;
- balanced journals, finality-only deposit credit, reversal, withdrawal freeze/release/settlement,
  unknown broadcast, and reorg restoration;
- Outbox claims, publisher restart, broker delivery, consumer deduplication, and sequence rejection;
- reconciliation transition and tenant rules;
- local and OAuth2/JWT authentication profiles;
- pgvector persistence, audit failure containment, approval expiry, and safe-action concurrency;
- strict MCP discovery/schema, authorization, bounds, timeout, audit failure, and tenant isolation.

## Deterministic Agent evaluation

Run the offline evaluation independently so a targeted Maven filter cannot accidentally omit it:

```powershell
cd backend
../mvnw.cmd -B -pl agent -am test `
  "-Dtest=AgentEvaluationTest" `
  "-Dsurefire.failIfNoSpecifiedTests=false"
```

The gate uses the mock model and needs no API key. Live compatible-provider smoke tests are opt-in and
must not replace deterministic CI evidence.

## Solidity verification

From `contracts`:

```powershell
forge test
```

This compiles `PaymentRouter`, test tokens, and deployment helpers and runs the Foundry tests. Run it
before the Java integration suite on a clean checkout.

## Frontend verification

From `frontend`:

```powershell
npm ci
npm run lint
npm run build
npm audit --audit-level=high
```

`npm run build` performs the Next.js production build and TypeScript checks. The audit command is a
dependency gate, not a statement that browser/application security has been completely assessed.

## Repository verification entrypoint

From the repository root:

```powershell
powershell -File scripts/verify.ps1
```

The script enforces `forge build` before the Maven verification. Consult
[the verification report](../test-report.md) for the last recorded environment-qualified run;
rerunning the commands is required for a new release commit.

## Release gate

Before publication, verify all of the following on the exact candidate commit:

1. Foundry build and tests.
2. Full Maven reactor, including Docker-backed integration tests.
3. Deterministic Agent evaluation.
4. Frontend clean install, lint, production build, and high-severity dependency audit.
5. Fresh PostgreSQL migration from an empty database.
6. Docker Compose bootstrap and API/console/observability smoke path.
7. Current-tree and full-public-history secret scans.
8. README/document link validation and required license decision.
9. A clean working tree and an exact record of the tested commit.

Test reports must state environment, skipped tests, and limitations. A local throughput sample is not
a production SLO or capacity claim.
