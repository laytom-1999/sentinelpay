# Observability

SentinelPay correlates HTTP requests, domain operations, chain/RPC work, asynchronous delivery, and
Agent calls with Micrometer observations. The local stack exports traces through OpenTelemetry and
metrics through the Spring Boot Prometheus actuator endpoint.

## Data path

```mermaid
flowchart LR
    App["Spring Boot observations"] --> Bridge["Micrometer tracing bridge"]
    Bridge --> OTLP["OTLP HTTP exporter"]
    OTLP --> Tempo["Tempo"]
    App --> Actuator["/actuator/prometheus"]
    Prometheus["Prometheus"] --> Actuator
    Grafana["Grafana"] --> Prometheus
    Grafana --> Tempo
    App --> Logs["Structured application logs + MDC traceId"]
```

`TraceIdFilter` uses the active tracing span when present. Otherwise it accepts a bounded caller
`X-Trace-Id` or creates a UUID, places it in MDC, and returns it in the response header. This makes a
request searchable across logs and tracing without putting merchant payloads into metric labels.

## Metrics

The implemented instrumentation includes operational signals for:

- payment counts by state and finalization latency;
- Outbox backlog and processed-event outcomes;
- open reconciliation cases;
- transaction-attempt transitions, nonce reservations, unknown broadcasts, and replacements;
- RPC provider selection and failures;
- indexer lag;
- aggregate available/frozen balances;
- withdrawals by state and settlement latency;
- Agent/tool outcomes and bounded execution observations.

Metric labels are deliberately aggregate and low-cardinality. Merchant IDs, transaction hashes,
questions, and raw payloads are evidence fields for authorized logs/audits, not general metric tags.

## Traces and logs

Controller and service observations preserve trace context through synchronous operations. The OTLP
endpoint defaults to `http://localhost:4318/v1/traces`; tracing and sampling are configurable through
the application environment. Local configuration enables detailed package logging for demonstration.
Agent audit rows also retain trace correlation while storing a question digest rather than the raw
question.

## Local stack

Docker Compose provides Prometheus, Tempo, and Grafana. The bundled troubleshooting dashboard
visualizes payment state, Outbox/processed events, reconciliation, RPC failures, payment finalization,
and indexer lag. Additional transaction, funds, withdrawal, and Agent observations are available from
Prometheus or traces but do not currently have dedicated bundled dashboard panels. The repository
includes fault-injection and observability verification scripts for the documented local drills.

Useful endpoints are:

- health: `http://localhost:8080/actuator/health`;
- Prometheus scrape source: `http://localhost:8080/actuator/prometheus`;
- Grafana: `http://localhost:3000`.

Sensitive configuration and environment endpoints are not exposed by the documented actuator
configuration.

## Operational interpretation

Metrics and traces identify where to investigate; they do not authorize automated funds repair. An
unknown-broadcast metric should lead to transaction evidence and, when necessary, a reconciliation
case. Indexer lag should be interpreted together with RPC errors and cursor state. Ledger aggregates
are monitoring projections, while journals remain the accounting evidence.

The bundled stack is a local validation environment. It has no repository-managed alert manager or
hosted SLO system, and local Tempo retention is intentionally short. Production deployment,
retention, alert routing, and capacity policy remain outside V1's demonstrated scope.
