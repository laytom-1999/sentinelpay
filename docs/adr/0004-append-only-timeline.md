# ADR 0004: Model payment history as append-only facts

- Status: accepted
- Date: 2026-07-30

Payment and chain lifecycle history is auditable only if historical facts cannot be overwritten. Each state observation is an appended timeline event, and corrections are represented by a later event with its own evidence reference. This supports reconciliation and makes AI explanations traceable to facts.
