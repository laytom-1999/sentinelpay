# SentinelPay k6 load tests

The test exercises three merchant-scoped local-profile API paths with deterministic sample data:

- payment creation;
- payment status reads;
- payment timeline reads.

It never submits a transaction and never touches a public network or real asset. The default
thresholds are test gates, not production SLOs: less than 1% HTTP failures, more than 99% checks,
create P95 below 500 ms, and read P95 below 250 ms.

## Run

Start SentinelPay in the `local` profile, then run from the repository root:

```powershell
powershell load-tests/run.ps1 -Profile smoke
powershell load-tests/run.ps1 -Profile baseline -SummaryFile baseline-local.json
powershell load-tests/run.ps1 -Profile soak -SummaryFile soak-local.json
```

When k6 runs in Docker Desktop it reaches the host application through
`http://host.docker.internal:8080`. Override `-BaseUrl` when the app uses another port.

| Profile | Duration | Create rate | Status rate | Timeline rate | Total target rate |
| --- | ---: | ---: | ---: | ---: | ---: |
| smoke | 10 s | 1/s | 2/s | 2/s | 5 requests/s |
| baseline | 60 s | 10/s | 30/s | 30/s | 70 requests/s |
| soak | 10 min | 2/s | 6/s | 6/s | 14 requests/s |

The `soak` profile is a non-blocking stability supplement. Run it with the local PostgreSQL profile,
messaging and indexer enabled, sample resource metrics, and execute periodic Anvil happy paths. It
does not establish production capacity or replace the focused nonce, ledger and reorg tests.

Machine-readable summaries are generated under `load-tests/results/`. A committed result is valid
only together with the matching environment and limitations in `docs/performance-report.md`.
