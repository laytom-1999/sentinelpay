# SentinelPay clean-room verification

**Run date:** 2026-08-11
**Source commit:** `4313498d5af557392fba7167bd7329d8ca00a3f4`
**Archive SHA-256:** `f641013f33c82c0cc0aba44a82b0ddfd47edb3884a8f0b015e9c6d79e9064960`
**Result:** passed after one reproducibility defect was found and fixed in the release workflow

This is a clean-directory verification of the implemented product commit, not a production
deployment or capacity test. The later Plan 21 final commit was separately archive-inspected as
recorded below; that inspection was not another clean-room build.

## Environment

| Item | Actual value |
| --- | --- |
| Host | Windows 11 / PowerShell 5.1 |
| JDK used by Maven | 21.0.10 through explicit `JAVA_HOME` |
| Maven | repository wrapper 3.9.11 |
| Docker Engine | 28.3.3, Docker Desktop, about 3.9 GiB assigned |
| Foundry | 1.7.1 |
| Node / npm | 22.18.0 / 10.9.3 |
| Archive | `git archive` ZIP, 1,511 tracked files; ignored build/local files absent |

The host's default `java` command was Java 17. The Maven wrapper was deliberately invoked with
`JAVA_HOME=C:\Dev\Java\jdk-21.0.10`, and the enforcer plus Spring test logs confirmed Java 21.0.10.

## Commands and results

| Step | Result | Observed wall time |
| --- | --- | ---: |
| Package and inspect commit | passed; no forbidden path or high-confidence credential pattern; SHA sidecar emitted | about 31 s |
| Extract into a new `%TEMP%` directory | passed | about 15 s |
| `forge test` | 8/8 passed; generated ignored bytecode fixtures | 3.4 s |
| `mvnw.cmd -B clean verify` with JDK 21 | 269 discovered, 267 executed, 0 failures/errors, 2 key-gated provider tests skipped; Flyway V1–V9 and Spotless passed | 2 min 39 s |
| `npm ci` | 348 packages; 0 vulnerabilities | 34 s |
| `npm run lint` and `npm run build` | passed; Next.js 16.3.0 produced 4 routes | about 54 s |

The successful sequence took about 4 minutes 45 seconds after extraction, using warm Docker images
and Maven/npm caches. It is not a promise that another machine will finish in the same time.

## Defect found during the first run

The first clean-room attempt ran Maven before Foundry and failed because
`contracts/out/MockUSDC.sol/MockUSDC.json` was absent. The directory is correctly Git-ignored, but
the Anvil integration tests consume the compiled bytecode. Previous local runs had hidden this
prerequisite through stale artifacts.

The release workflow was corrected in three places:

- `scripts/verify.ps1` and `scripts/verify-capstone.ps1` now run `forge build` first;
- the Maven GitHub Actions job installs pinned Foundry and builds contract fixtures before verify;
- README, quickstart and the test report now put Foundry before Maven.

The archive was extracted into a second new directory and the entire sequence then passed.

A later direct run of `scripts/verify-capstone.ps1` also exposed that the shell's default Java 17
could be selected when `JAVA_HOME` was absent. The shared Maven launcher now verifies JDK 21 from
the caller's `JAVA_HOME`, a validated local fallback, or the Java on `PATH`, and otherwise fails with
an explicit setup message. Re-running the Capstone script with `JAVA_HOME` removed passed all 122
non-billable tests and skipped only the two key-gated provider calls.

## What the clean-room gate proves

- The archived source can regenerate Solidity bytecode and execute the real Anvil deposit,
  withdrawal, payment, reorg and transaction-attempt tests.
- Payment/funds MVC tests cover merchant-scoped status, timeline, balance, journal and operation
  queries; Agent tests cover RAG citations, read-only tools and refusal behavior.
- PostgreSQL/pgvector migrations, durable nonce/attempts, ledger invariants, Agent persistence,
  Redpanda delivery, the frontend and contract tests do not rely on the original working directory.

It does not prove public-testnet availability, mainnet safety, custody, a real provider response,
production SLOs or a manual browser demo. The two billable real-provider smoke tests remained
skipped because no model key was supplied.

## Plan 21 final-commit archive inspection

After Plan 21 was committed, `scripts/package-release.ps1 -Ref 8d45963` was run against commit
`8d45963934165cd7f8080a6d5b0cb02b7322f199`. The inspected archive contained 1,515 tracked files,
no forbidden path or high-confidence credential pattern, and had SHA-256
`76acb72ec6d8b9db283b09cb460787d1f61a8bcbc3e50bbaf95b0fa43c57d8d2`.

This was a commit-exact packaging and secret/artifact inspection only. The clean-room Foundry,
Maven and frontend results in this report remain attributable to source commit `4313498` and are
not relabelled as results for `8d45963`.

## Plan 24 implementation-commit archive inspection

After Plan 24 implementation was committed, `scripts/package-release.ps1 -Ref f7d7651` was run
against commit `f7d7651f90d898fd9753d511c2f66c172468fb22`. The inspected archive contained 1,519
tracked files, no forbidden path or high-confidence credential pattern, and had SHA-256
`e52c476814fd21f3cb080c294b0652f009c8cbbccaa673c6693eb18415cbb58b`.

The final gates were then rerun in that committed working tree: Maven 281 discovered / 279 executed
with two key-gated provider tests skipped, Capstone 130 / 128 with the same two skips, Agent eval
65/65, Foundry 8/8, frontend locked install/lint/build with zero vulnerabilities, and six-service
Compose configuration all passed. The environment was Java 21.0.10, Maven Wrapper 3.9.11, Docker
Desktop Engine 28.3.3, Foundry 1.7.1, and Node 22.18.0 / npm 10.9.3; no final gate failed.

This is commit-exact packaging plus a post-commit gate rerun, not a second clean-room extraction.
The external provider remained untested because no dedicated API key was supplied. Historical
clean-room results above remain attributable only to commit `4313498`.
