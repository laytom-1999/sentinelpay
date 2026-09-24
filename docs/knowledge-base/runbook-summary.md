---
title: Runbook summary
version: 1
effective: 2026-08-04
source: docs/runbook.md
chains: [31337, 84532]
---

# Runbook summary

Operational responses must never move assets, resubmit transactions, or edit payment state.

- RPC unavailable: keep the configured chain boundary; submission failures park the payment in `SUBMISSION_FAILED` and reconciliation takes over. Recovery needs no manual backfill.
- Receipt delay: distinguish a missing receipt from low confirmations. Low confirmations are normal; a `CONFIRMED` payment is not finished. Do not lower the confirmation threshold.
- Receipt timeout: the payment becomes `EXPIRED` and requires a reconciliation case; never mark it failed-and-done.
- Index lag: compare the safe head with the cursor; deduplication by `(chain_id, tx_hash, log_index)` makes rescans safe.
- Outbox backlog: unpublished rows are retried by the polling publisher; never delete them. Kafka success is never the source of payment truth.
- Duplicate or out-of-order events: consumers are idempotent by event ID; out-of-order events are recorded as `OUT_OF_ORDER` for review instead of being applied.
