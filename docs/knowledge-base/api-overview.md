---
title: API overview
version: 1
effective: 2026-08-04
source: docs/api-contract.md
chains: [31337, 84532]
---

# API overview

All endpoints are merchant-scoped and require a bearer identity. Errors are stable machine-readable
codes with a trace ID; stack traces and credentials are never exposed.

- `POST /api/v1/payments` creates a payment intent with an `Idempotency-Key`; replays with the same body return the same payment.
- `GET /api/v1/payments` and `GET /api/v1/payments/{id}` list and read payments; `GET /api/v1/payments/{id}/timeline` returns business and chain facts.
- `POST /api/v1/payments/{id}/submit` starts the controlled submission; `POST /api/v1/payments/{id}/reconcile` opens the single reconciliation case.
- `GET /api/v1/reconciliation-cases` and `GET /api/v1/reconciliation-cases/{id}` expose cases; `POST /api/v1/reconciliation-cases/{id}/actions` records audited human actions.
- `POST /api/v1/operations/copilot/query` asks the operations copilot; it answers with facts, citations, and recommendations only.
