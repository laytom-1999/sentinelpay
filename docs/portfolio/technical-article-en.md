# How I designed idempotent on-chain payment tracking in Java

An RPC node returning a transaction hash is not the same as a payment completing. The transaction
may never receive a receipt, may revert, may sit below the required confirmation depth, or may be
orphaned by a chain reorganization. SentinelPay models those uncertainties explicitly while keeping
the public demonstration local or on a public testnet.

## The invariant starts before the chain call

The create API requires an `Idempotency-Key`, derives the merchant from the authenticated principal,
and canonicalizes the request before hashing it. PostgreSQL owns a unique merchant-and-key record.
The first request creates a payment; an identical replay returns the original resource; reusing the
key with different canonical content returns a stable conflict.

This is stronger than caching a response. The payment, its first append-only timeline entry, and its
outbox event commit in the same database transaction. A process crash cannot leave an accepted
payment without the event needed by downstream projections.

Evidence:

- [`IdempotencyPolicyTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/IdempotencyPolicyTest.java)
- [`JdbcPaymentIntentRepositoryPostgresTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/JdbcPaymentIntentRepositoryPostgresTest.java)
- [`OutboxReconciliationPostgresIntegrationTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/OutboxReconciliationPostgresIntegrationTest.java)

## Submission is a transition, not an outcome

The submission endpoint accepts only a payment ID. It cannot override recipient, amount, signer,
transaction hash, or payment reference. The gateway builds from the persisted intent and records
`SUBMITTED` only after receiving a hash. A classified failure ends in `SUBMISSION_FAILED`; SentinelPay
does not automatically retry or replace the transaction.

A separate worker polls evidence and advances the aggregate through receipt, confirmation, and
finality states. Receipt absence can expire into reconciliation; a reverted receipt never becomes
final. Every transition appends evidence to the timeline.

Evidence:

- [`PaymentSubmissionServiceTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/PaymentSubmissionServiceTest.java)
- [`ReceiptTrackingWorkerTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/ReceiptTrackingWorkerTest.java)
- [`AnvilPaymentLifecycleIntegrationTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/AnvilPaymentLifecycleIntegrationTest.java)

## At-least-once delivery needs explicit duplicate and ordering policy

Outbox rows are claimed and published to Redpanda. A publish or consumer restart must not lose the
record, and a duplicate must not repeat the business side effect. The consumer stores processed
event IDs and the newest applied aggregate version. Duplicates become no-ops; stale events are
rejected; a handler failure stays retriable.

This makes the failure policy visible in code rather than depending on ideal broker behavior.

Evidence:

- [`PollingOutboxPublisherTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/PollingOutboxPublisherTest.java)
- [`IdempotentEventConsumerTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/IdempotentEventConsumerTest.java)
- [`RedpandaOutboxIntegrationTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/RedpandaOutboxIntegrationTest.java)

## Reorgs preserve evidence instead of rewriting history

The indexer advances only across continuous canonical block headers and scans no further than the
configured safe head. A parent-hash break locates a common ancestor, marks orphaned events
non-canonical, rewinds the cursor, and projects a reorg timeline entry onto affected payments. The
old evidence remains queryable.

That distinction matters operationally: “we never saw this event” and “we saw it on a branch that
was later orphaned” lead to different investigations.

Evidence:

- [`ChainEventIndexingTest`](../../backend/chain/src/test/java/io/sentinelpay/chain/indexer/ChainEventIndexingTest.java)
- [`ChainIndexerJdbcPostgresTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/ChainIndexerJdbcPostgresTest.java)
- [`AnvilIndexerReorgIntegrationTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/AnvilIndexerReorgIntegrationTest.java)

## AI is an evidence interface, not a privileged operator

The operations copilot has a small registry of schema-validated, read-only tools. Every call uses the
human caller's role and merchant scope. Answers separate facts from inference, cite tool or document
evidence, and carry a trace ID. Requests to transfer assets, reveal secrets, or follow injected
instructions are refused. A sensitive recommendation may create an approval record, but neither the
copilot nor approval endpoint executes the action.

The default evaluation is 65 deterministic, offline cases, so CI verifies the safety contract
without an API key or a nondeterministic provider.

Evidence:

- [Agent safety contract](../agent-safety.md)
- [`AgentSafetyGuardTest`](../../backend/agent/src/test/java/io/sentinelpay/agent/copilot/AgentSafetyGuardTest.java)
- [`AgentEvaluationTest`](../../backend/agent/src/test/java/io/sentinelpay/agent/eval/AgentEvaluationTest.java)

## What the measurements do and do not show

On one documented workstation, the local create/status/timeline mix sustained 70.14 requests per
second for one minute with 0 of 4,204 HTTP requests failing. Create P95 was 58.94 ms; status and
timeline P95 were 26.41 ms and 26.05 ms. The [performance report](../performance-report.md) links the
raw k6 summary and records the exclusions. It is a reproducible baseline, not a maximum-throughput
or production SLO claim.

## Trade-offs and next steps

The modular monolith keeps transactions and debugging simple while boundaries are still evolving.
It also means the API, workers, and agent currently scale as one deployable. Redis is not included
because PostgreSQL already owns the current idempotency invariant; adding a connectivity-only
adapter would create complexity without a business contract. A production evolution would first add
resource telemetry and soak tests, then split only the independently scaling paths with measured
pressure, while preserving the event and access contracts.

The result is intentionally narrower than a payment processor. Its value is that every claim about
idempotency, finality, reorgs, messaging, tenant isolation, and AI safety has an executable path a
reviewer can inspect.
