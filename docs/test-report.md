# SentinelPay verification report

**Verification date:** 2026-08-20

**Scope:** local repository quality gates

**Status:** all documented local quality gates passed

This report maps each reliability and safety claim to an executable test layer. Counts below come
from the final local gate run; no estimated values are used.

## Test matrix

| Concern | Test layer and environment | Representative evidence | Status |
| --- | --- | --- | --- |
| Solidity contracts | Foundry unit tests + Anvil integration | MockUSDC authorization; PaymentRouter references/events/deduplication; MockUSDC and MockDAI decimal-aware deposit fixtures | Implemented |
| Domain values and state | JUnit unit tests | atomic amounts, canonical addresses, legal payment transitions, append-only timeline | Implemented |
| Access and tenancy | JUnit + MVC + PostgreSQL | local bearer and OAuth2/JWT profiles, claim mapping, RBAC, merchant-scoped reads, invalid-token rejection, cross-tenant non-disclosure | Implemented |
| PostgreSQL schema | Testcontainers PostgreSQL + pgvector | Flyway V1-V11, payment/idempotency, durable nonce/attempts, funds ledger, withdrawals, outbox, reconciliation, indexer cursor, Agent audit/approval/vector index, safe-action budget/lease, approval expiry | Isolated integration |
| Transaction runtime | JUnit + Testcontainers PostgreSQL/Anvil | cross-instance nonce uniqueness, PREPARED/SIGNED restart recovery, unknown broadcast, exact-byte rebroadcast, EIP-1559 replacement, bounded dual RPC, exact-hash safe execution | Isolated integration |
| Payment lifecycle | JUnit + Testcontainers Anvil/PostgreSQL | separate approval/payment attempts, receipt, confirmation, finality, revert, timeout/unknown result | Isolated integration |
| Reorg handling | JUnit + Testcontainers Anvil/PostgreSQL | snapshot/revert, parent-hash break, orphan evidence, cursor rewind | Isolated integration |
| ERC20 deposit and ledger | JUnit + MVC + Testcontainers PostgreSQL/Anvil | two token fixtures, registry filtering, finality credit, balanced journal constraints, concurrent deduplication, reorg reversal, tenant isolation | Isolated integration |
| ERC20 withdrawal and settlement | JUnit + MVC + Testcontainers PostgreSQL/Anvil | request-hash idempotency, cross-instance no-overdraft lock, freeze/release/settlement journals, unknown-result recovery, manual replacement, restart, receipt revert, finality, real transfer, reorg restore, tenant isolation | Isolated integration |
| Outbox and Redpanda | JUnit + Testcontainers Redpanda/PostgreSQL | atomic commit, restart recovery, duplicate ledger, aggregate ordering | Isolated integration |
| Reconciliation | JUnit + MVC + PostgreSQL | deterministic rules, one open case, audited legal human actions | Implemented |
| Agent tools | JUnit | JSON schema, bounded/closable execution, timeout cancellation, unique controlled approval capability, allow-list, role and tenant checks | Implemented |
| Read-only MCP adapter | JUnit + official Java MCP client | fixed revision negotiation, exact read-only allow-list, strict schemas, auth/tenant isolation, pagination/result/timeout bounds, durable audit, REST/Agent fact parity | Implemented / local-only |
| Agent safety | deterministic offline evaluation | 65 cases: normal, missing evidence, injection, authorization, dangerous actions | Implemented |
| Spring AI runtime | JUnit + opt-in smoke test | typed structured output, mutually exclusive native-tool/final-answer modes, non-executing tool callbacks, malformed arguments, bounded provider execution, timeout cancellation/rate limit; Alibaba live smoke 2/2 | Implemented / opt-in external call |
| Agent persistence and RAG | JUnit + Testcontainers pgvector | vector write/rebuild/top-k, merchant/global metadata isolation, retrieval-failure audit, durable audit/approval reload, TTL expiry and concurrent approval convergence | Isolated integration |
| Human approval | JUnit + MVC + PostgreSQL | request idempotency, configurable TTL, lazy/batched expiry, atomic terminal transitions, role checks, legal decisions, no execution side effect | Implemented |
| Safe ERC20 Agent action | JUnit + MVC + Testcontainers PostgreSQL/Anvil | strict untrusted draft, deterministic policy, atomic cumulative cap, pinned-block simulation, exact approval hash, independent signer gate, one-time lease/restart recovery, real ERC20 finality/reorg | Isolated integration |
| API and frontend | MVC tests + ESLint + Next production build | stable errors, controller contract, console compile/lint | Implemented |
| Load-test contract | k6 Docker inspect + local run | create/status/timeline scenarios, checks, thresholds, raw summary | Implemented |
| Capstone evidence | Focused Maven selector + clean-room archive | four product flows, six failure proofs, commit-exact packaging, fresh-directory contracts/backend/frontend gates | Passed |

Redis is not included in the runtime or Compose environment. PostgreSQL already owns the current
idempotency and consistency invariants, and a connectivity-only Redis test would not prove
application behavior.

## Quality-gate commands

```powershell
cd contracts
forge test

cd ..
powershell -File scripts/verify.ps1
cd backend
../mvnw.cmd -B -pl agent -am test "-Dtest=AgentEvaluationTest" "-Dsurefire.failIfNoSpecifiedTests=false"

cd ../frontend
npm ci
npm run lint
npm run build

cd ..
docker run --rm -v "${PWD}/load-tests:/work" grafana/k6:2.1.0 inspect /work/sentinelpay-api.js
```

Foundry runs first because `contracts/out` is intentionally ignored while the Anvil integration
tests consume its compiled bytecode. `scripts/verify.ps1` repeats the cheap `forge build` prerequisite
before Maven, so a fresh archive cannot accidentally depend on artifacts from an older checkout.

The GitHub Actions workflow runs the same Maven, mock-agent, Foundry, frontend, and k6 contract
gates. Real-provider smoke tests are opt-in and never block default CI.

## Final run results

| Gate | Result | Evidence |
| --- | --- | --- |
| Maven `verify` | Passed | 323 discovered, 321 executed, 0 failures/errors, 2 opt-in real-provider smoke tests skipped |
| Domain | Passed | 12 / 12 |
| Chain | Passed | 35 / 35, including simulation pinning/revert/failover and exact-payload runtime contracts |
| Payment | Passed | 26 / 26 |
| Funds | Passed | 15 / 15, including safe-action preparation, approval bypass rejection, failure release and exact-payload recovery |
| Reconciliation | Passed | 13 / 13 |
| Agent | Passed | 126 / 126, including approval TTL/concurrency/time-boundary/forward migration, read-only boundary regressions, 9 safe-action policy/concurrency/restart cases and 6 actual PostgreSQL/pgvector persistence cases |
| MCP adapter | Passed | 8 / 8, including strict discovery, facade parity, malformed/oversized input, timeout, audit failure and concurrent tenant isolation |
| Spring application | Passed | 53 / 55 executed, including 4 OAuth2/JWT profile tests and 3 official MCP client endpoint tests; only the two key-gated real-provider smoke tests were skipped |
| Testcontainers integration | Passed | 39 / 39: 6 Agent PostgreSQL/pgvector persistence tests plus 33 integration-module tests across PostgreSQL/pgvector, Redpanda, and Anvil; Flyway reached V11 and the V10-to-V11 approval backfill passed |
| Contracted mock Agent evaluation | Passed | 65 / 65 in the independent CI command |
| Foundry | Passed | 8 / 8 Solidity tests |
| Frontend | Passed | Next.js 16.3.0 locked install, ESLint, type checking, production build, and high-severity audit; 4 routes built |
| Browser console integration | Passed | real browser loaded payments from `localhost:3001`, opened finalized detail and reconciliation, and reported no application errors |
| OpenAPI | Passed | Redocly 2.4.0 validation with 0 errors and 0 warnings |
| k6 contract | Passed | pinned `grafana/k6:2.1.0 inspect` |
| k6 baseline | Passed | 4,204 requests, 0 failures, 8,406 / 8,406 checks; see performance report |
| 10-minute local soak | Passed | 8,404 requests, 0 failures, 16,806 / 16,806 checks, 0 dropped iterations; 12 periodic Anvil payments plus 1 post-run end check finalized, with 0 duplicate nonce groups, 0 unpublished Outbox rows and 0 unbalanced journals in post-run state |
| Observability release drill | Passed | health/liveness/readiness, sensitive endpoint exclusion, RPC failure metric, Prometheus scrape, Tempo trace lookup and Grafana health |
| Focused capstone | Passed | 130 discovered, 128 executed, 0 failures/errors, 2 key-gated real-provider tests skipped; 12 selected integration tests passed |
| Alibaba real-provider smoke | Passed | 2 / 2 with `qwen3.7-flash` non-thinking mode and `text-embedding-v4`: schema-valid cited RAG answer plus native allow-listed tool call |
| Clean-room release | Passed | source commit `4313498d5af5`; Foundry 8/8, Maven 267/269 executed, frontend locked install/lint/build, inspected 1,511 tracked files |
| Plan 21 final archive inspection | Passed | source commit `8d4596393416`; 1,515 tracked files; SHA-256 `76acb72ec6d8b9db283b09cb460787d1f61a8bcbc3e50bbaf95b0fa43c57d8d2`; inspection only, not a clean-room rerun |
| Plan 24 implementation archive inspection | Passed | source commit `f7d7651f90d8`; 1,519 tracked files; SHA-256 `e52c476814fd21f3cb080c294b0652f009c8cbbccaa673c6693eb18415cbb58b`; post-commit gates rerun in the committed worktree, not a clean-room rerun |

The Maven total includes the 65 parameterized Agent evaluation cases once. The separate contracted
Agent row shows that the dedicated CI invocation also succeeds; it is not added to the Maven total.

The 2026-08-20 explicit Alibaba Cloud Model Studio run used `qwen3.7-flash` with thinking disabled
and `text-embedding-v4`. Both key-gated tests passed in 10.78 seconds (14.84 seconds for the Maven
reactor): the RAG path produced evidence, allowed `runbook` citations and an `ANSWERED` audit outcome;
the tool path returned a native allow-listed `search_runbook` call. The prompt contract now makes
native-tool and final-JSON modes mutually exclusive, and the smoke test no longer accepts the safe
`INVALID_MODEL_OUTPUT` degradation as a successful provider result. This single run proves endpoint
compatibility, not provider uptime, comparative quality, or a cost envelope.

The same 2026-08-20 working tree first passed a Docker-off keyless `mvn -B verify` gate in 50.36
seconds, with the two provider tests and 39 Testcontainers tests explicitly skipped. Docker Desktop
was then started and the final complete keyless gate passed in 2:58: 323 tests were discovered, 321
executed, and only the two opt-in provider tests were skipped. All 10 reactor modules and Spotless
checks passed, including Agent PostgreSQL/pgvector 6/6 and the integration module 33/33 across
PostgreSQL/pgvector, Redpanda, and Anvil.

The 2026-08-14 approval-TTL and OAuth2/JWT closure rerun used JDK 21.0.10, Maven Wrapper 3.9.11,
Docker Desktop Engine 28.3.3 and disposable Testcontainers. The first Docker-off pass completed
with container tests skipped; Docker was then started and the complete `mvn -B verify` gate passed
322 discovered / 320 executed / 2 key-gated skipped, including Agent PostgreSQL 6/6,
integration-tests 33/33, Flyway V1-V11 and a V10-to-V11 legacy approval backfill. JWT coverage verifies valid claim mapping, tenant and
role boundaries, missing/invalid/local-fixture token rejection, and malformed claim rejection. No
external identity provider or real model call was made, so this is resource-server contract evidence,
not an IdP deployment or provider-quality claim.

The 2026-08-13 local release-closure rerun used JDK 21.0.10, Docker Desktop Engine 28.3.3,
Foundry 1.7.1 and Node 22.18.0/npm 10.9.3. `scripts/verify.ps1` completed in 3:07 with the same
314 discovered / 312 executed / 2 key-gated skipped total and no failures or errors. Foundry 8/8,
the independent Agent evaluation 65/65, frontend lint/type/production build and high-severity npm
audit also passed. The short soak and observability rows are supplements and do not change the
project's local/testnet or non-production boundary.

Plan 22's final local gate was rerun with Java 21.0.10, Maven Wrapper 3.9.11, Docker Desktop Engine
28.3.3 and Foundry 1.7.1. The first full run exposed a nullable pagination-cursor regression in the
Agent evaluation and stopped at case 12/65. The cursor is now omitted when no next page exists; the
independent evaluation then passed 65/65 and the complete gate passed with no failures. Frontend and
historical release rows above retain their previously recorded Node/npm evidence because Plan 22 did
not change the console. At that Plan 22 run, the two external real-provider smoke tests remained
skipped because no dedicated API key was provided; the later 2026-08-20 live result is recorded above.

The exact mapping from the four capstone flows and six failure proofs to test methods is in the
[capstone evidence map](./capstone-evidence.md). The first failed clean-room attempt, corrected
Foundry-before-Maven prerequisite, environment, timings and SHA-256 are preserved in the
[clean-room report](./clean-room-report.md); the failure is not omitted from the evidence.

The first local Maven attempt stopped before tests because the shell defaulted to Java 8/Maven 3.8.5.
The successful run used the repository wrapper (Maven 3.9.11) with JDK 21.0.10, which is the enforced
and documented build contract.

### Frontend dependency and browser regression

The console was migrated from Next.js 15.5.22 to 16.3.0 with React 19.2.8 and the native flat ESLint
configuration. `npm audit --audit-level=high` now reports zero vulnerabilities and is a CI gate.
Lint, type checking, and the production build pass after the migration.

The local CORS contract now allows the documented console origin `http://localhost:3001`; Grafana
continues to own port 3000. Three MVC regression tests cover the allowed preflight, an untrusted
origin, and exclusion of actuator endpoints. A real browser loaded the payment list, finalized
detail and reconciliation action without application errors, while Grafana loaded the payment
troubleshooting dashboard in the same local drill.

## Known boundaries

- Testcontainers integration tests require Docker and use disposable PostgreSQL/pgvector, Redpanda, and Anvil
  instances rather than developer-shared services.
- The 65-case mock Agent suite is deterministic and keyless. It validates the safety contract, not
  the quality or uptime of an external model provider.
- The two real-provider smoke tests cover one cited RAG answer and one read-only native tool call.
  They passed against Alibaba Cloud Model Studio on 2026-08-20 but remain skipped unless
  `SENTINELPAY_AI_API_KEY` is explicitly supplied, so default CI is still keyless and network-free.
- The MCP endpoint is a local/demo integration: it is disabled by default, restricted to the `local`
  profile and loopback host/origin checks, and is not presented as a public production deployment.
- Strict MCP schema and unknown-tool failures rejected by the SDK before adapter dispatch are visible
  as protocol errors but do not create Agent tool audit rows.
- Public-testnet and observability drills are documented separately in the
  [release checklist](./demo/release-checklist.md); they are not default CI dependencies.
- Performance evidence and its limitations are in the [performance report](./performance-report.md).
