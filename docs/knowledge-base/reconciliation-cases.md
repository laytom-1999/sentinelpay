---
title: Reconciliation cases
version: 1
effective: 2026-08-04
source: docs/architecture/reconciliation.md
chains: [31337, 84532]
---

# Reconciliation cases

Every uncertain or failed payment path becomes an audited case instead of a silent failure.

Reasons: `RECEIPT_TIMEOUT`, `RECEIPT_REVERT`, `SUBMISSION_FAILED`, `REORG_NO_REPLACEMENT`,
`AMOUNT_OR_RECIPIENT_MISMATCH`, `MANUAL_REQUEST`.

- One payment has at most one non-resolved case; repeated requests return the existing case.
- Case lifecycle: `OPEN` → `ACKNOWLEDGED`/`INVESTIGATING` → `RESOLVED`/`ESCALATED`. Every move records operator, time, and note.
- Only `RESOLVED` closes a payment in `RECONCILIATION_REQUIRED` into `MANUALLY_RESOLVED`.
- Case actions never resubmit transactions and never move assets.
