# SentinelPay local performance baseline

**Run date:** 2026-08-10

**Result:** all configured thresholds passed

**Raw k6 summary:** [`load-tests/results/baseline-20260810.json`](../load-tests/results/baseline-20260810.json)

This is a reproducible development baseline, not a capacity claim or production SLO. The workload
measures persisted payment creation and two merchant-scoped reads. It deliberately excludes chain
submission, receipt polling, public-network latency, Redpanda, and the frontend.

## Environment

| Item | Value |
| --- | --- |
| Host | Windows 11 Pro `10.0.22631` |
| CPU | Intel Core i7-10700, 8 physical / 16 logical cores |
| Host memory | 31.8 GiB |
| Docker Engine | 28.3.3, configured with 2 CPUs and 4,108,054,528 bytes (~3.83 GiB) |
| Java | OpenJDK 21.0.10 |
| k6 | `grafana/k6:2.1.0`, Linux/amd64 |
| Application | Spring Boot local + postgres profiles, port 18092 |
| Database at measurement time | isolated `postgres:17.5-alpine` container with an empty database and Flyway V1-V5 |
| Persistence | PostgreSQL payment, timeline, and outbox writes enabled |
| Disabled paths | chain submission, messaging, and indexer |
| Resource limits | no explicit JVM heap or per-container CPU/memory limit beyond Docker Desktop defaults |

The application ran as a host JVM and PostgreSQL ran in Docker. No application/container CPU or
memory samples were captured, so this report makes no utilization or saturation claim.

## Workload and thresholds

The baseline used constant-arrival-rate scenarios for 60 seconds:

| Scenario | Target rate | Operation | Threshold |
| --- | ---: | --- | --- |
| `create_payment` | 10 req/s | `POST /api/v1/payments` with a unique idempotency key | P95 < 500 ms, error rate < 1% |
| `read_status` | 30 req/s | `GET /api/v1/payments/{seedId}` | P95 < 250 ms, error rate < 1% |
| `read_timeline` | 30 req/s | `GET /api/v1/payments/{seedId}/timeline` | P95 < 250 ms, error rate < 1% |

All semantic checks were also required to pass at a rate greater than 99%. A setup request creates
the seed payment before the three scenarios start; this accounts for one additional HTTP request in
the global count.

## Results

| Metric | Achieved rate/count | P50 | P95 | P99 | Max | Errors |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| All HTTP requests | 4,204 / 70.14 req/s | 18.67 ms | 46.61 ms | 55.26 ms | 117.37 ms | 0 / 4,204 |
| Create payment | 601 / 10.03 req/s | 43.69 ms | 58.94 ms | 86.16 ms | 117.37 ms | 0 / 601 |
| Read status | 1,801 / 30.05 req/s | 18.08 ms | 26.41 ms | 32.73 ms | 48.59 ms | 0 / 1,801 |
| Read timeline | 1,801 / 30.05 req/s | 18.14 ms | 26.05 ms | 32.38 ms | 45.85 ms | 0 / 1,801 |

- Completed iterations: 4,203; interrupted iterations: 0; dropped iterations: 0.
- Semantic checks: 8,406 / 8,406 passed.
- The isolated database contained 614 payments and 614 outbox rows after smoke plus baseline runs.
- Every latency, error-rate, and check-rate threshold passed.

## Reproduction

Start the application with an isolated PostgreSQL database and the same feature exclusions, then run:

```powershell
powershell -File load-tests/run.ps1 -Profile baseline -BaseUrl http://host.docker.internal:18092 `
  -SummaryFile load-tests/results/baseline.json
```

The runner pins k6 and validates that the summary output is a file. `smoke` is available for a
10-second contract check before the baseline:

```powershell
powershell -File load-tests/run.ps1 -Profile smoke -BaseUrl http://host.docker.internal:18092
```

## Interpretation and limitations

The result establishes that this exact workstation sustained the configured 70 req/s local mix for
one minute without HTTP or semantic failures. It does not establish maximum throughput, long-run
stability, production database performance, geographic latency, EVM submission throughput, or a
safe production load. A capacity study would require isolated load generators, fixed resource
limits, warm-up, repeated runs, CPU/heap/database telemetry, larger data volumes, longer soak tests,
and production-representative chain and messaging paths.

The repository now uses a pgvector PostgreSQL image and Flyway V1–V11 for current integration tests.
The historical baseline above was measured before those schema additions and is intentionally not
relabelled or extrapolated; no new performance claim is made for the funds or Agent persistence
paths.

## Ten-minute stability supplement

**Run date:** 2026-08-13

**Raw summaries:** [`soak-20260813.json`](../load-tests/results/soak-20260813.json) and
[`soak-resource-20260813.json`](../load-tests/results/soak-resource-20260813.json)

This non-blocking soak used the then-current Flyway V1–V10 PostgreSQL/pgvector schema with local Anvil,
Redpanda messaging and the indexer enabled. k6 held 2 creates/s, 6 status reads/s and 6 timeline
reads/s for 10 minutes. Twelve periodic real Anvil payments ran alongside the API traffic; a final
post-run payment and duplicate-HTTP drill provided an additional end check.

| Evidence | Result |
| --- | --- |
| HTTP and semantic checks | 8,404 requests, 0 failures; 16,806 / 16,806 checks; 0 dropped iterations |
| P95 during soak | create 146.90 ms; status 24.46 ms; timeline 24.25 ms |
| Chain probes | 12 periodic + 1 post-run end-check payment reached `FINALIZED`; each recipient balance delta was 12,500,000 atomic units |
| Nonce / Outbox | Post-run state contained 13 chain transactions and 0 duplicate nonce groups; 1,310 Outbox rows and 0 unpublished |
| Indexer / ledger | Post-run cursor present; 14 deposits and 14 journals; 0 unbalanced journals |
| JVM samples | 20 samples: 187.3–278.6 MiB used memory, 36–37 live threads |

The memory series repeatedly fell after garbage collection and thread count remained bounded during
this short run. This is stability evidence for the selected local workload, not a leak proof,
capacity result, production SLO or substitute for a longer instrumented endurance study.
