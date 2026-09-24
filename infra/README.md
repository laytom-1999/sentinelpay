# SentinelPay local infrastructure

The Compose environment is exclusively for local development. It includes PostgreSQL, Redpanda, Anvil, Prometheus, Tempo, and Grafana.

## Start

```powershell
Copy-Item .env.example .env
# Replace the two password placeholders in .env.
docker compose up -d
docker compose ps
```

| Service | Local endpoint |
| --- | --- |
| PostgreSQL | `localhost:5432` |
| Redpanda Kafka | `localhost:19092` |
| Redpanda Schema Registry | `http://localhost:18081` |
| Anvil JSON-RPC | `http://localhost:8545` |
| Prometheus | `http://localhost:9090` |
| Tempo query API | `http://localhost:3200` |
| Tempo OTLP gRPC / HTTP | `localhost:4317` / `http://localhost:4318` |
| Grafana | `http://localhost:3000` |

No value in this environment is valid for a public network or production use. Compose volumes retain local data across restarts; use `docker compose down` to stop services without deleting them.

## Observability drill

From the repository root, run the safe RPC-failure drill:

```powershell
powershell -File infra/verify-observability.ps1
```

It uses an unreachable local RPC endpoint, validates the failure metric and end-to-end OTLP trace,
and removes its temporary Prometheus target and application process when finished. See
`docs/runbook.md` for the expected result and investigation steps.

## Redpanda topics

Outbox topics follow the payment event wire names one-to-one (for example `payment.created.v1`, `payment.finalized.v1`, `payment.requires_reconciliation.v1`, `payment.reorg_detected.v1`). Local development may rely on Redpanda auto topic creation; explicit `rpk topic create` is only required when auto creation is disabled.

The application keeps messaging and indexing workers off by default. With the `postgres` profile and local chain settings configured, enable them explicitly:

```powershell
$env:SENTINELPAY_MESSAGING_ENABLED = 'true'
$env:SENTINELPAY_KAFKA_BOOTSTRAP_SERVERS = 'localhost:19092'
$env:SENTINELPAY_INDEXER_ENABLED = 'true'
```
