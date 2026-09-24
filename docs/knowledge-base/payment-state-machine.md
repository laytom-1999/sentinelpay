---
title: Payment state machine
version: 1
effective: 2026-08-04
source: docs/architecture/payment-flow.md
chains: [31337, 84532]
---

# Payment state machine

A payment moves only through the SentinelPay state machine. Chain events are evidence; they never
edit the status field directly.

- `CREATED` → `SUBMISSION_REQUESTED` when submission starts.
- `SUBMISSION_REQUESTED` → `SUBMITTED` once a transaction hash exists, or `SUBMISSION_FAILED` on gateway failure.
- `SUBMITTED` → `CONFIRMED` when a successful receipt is found, or `EXPIRED` on timeout or revert.
- `CONFIRMED` → `FINALIZED` only after the configured confirmation threshold, or `REORGED` when the canonical block changes.
- `SUBMISSION_FAILED`, `EXPIRED`, and `REORGED` may move to `RECONCILIATION_REQUIRED`; resolving the case moves the payment to `MANUALLY_RESOLVED`.

`FINALIZED` is the only state that counts as a completed successful payment. `CONFIRMED` is not
final. Any retry must create a new business action linked to the original payment; the original
transaction hash is never overwritten.
