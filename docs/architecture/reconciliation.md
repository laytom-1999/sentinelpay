# Reconciliation

Reconciliation is the audited boundary for a domain state that cannot be resolved safely from the
currently available database and chain evidence. It makes uncertainty visible without turning an
operator case into an asset-execution mechanism.

## Why reconciliation exists

Database truth records intent, signed bytes, attempts, journals, and the evidence already observed.
Chain truth can be incomplete or revised: an RPC can time out after accepting a transaction, a nonce
can be consumed without the expected hash, a receipt can revert, or a previously canonical block can
be displaced. When deterministic recovery cannot prove one outcome, silently retrying or editing a
balance could duplicate an asset movement.

## Case model

`ReconciliationCase` references exactly one payment or one withdrawal and contains a merchant,
reason, evidence snapshot, opener, and timestamps. The lifecycle is:

```text
OPEN -> ACKNOWLEDGED | INVESTIGATING | ESCALATED | RESOLVED
ACKNOWLEDGED -> INVESTIGATING | ESCALATED | RESOLVED
INVESTIGATING -> ESCALATED | RESOLVED
ESCALATED -> RESOLVED
```

`RESOLVED` is terminal. Each transition appends a `ReconciliationAction` with actor, note, and time.
The store enforces one open case per aggregate so retries converge on the same operational work item.

Implemented reasons cover receipt timeout/revert, submission failure, broadcast uncertainty, a reorg
without a replacement, amount/recipient mismatch, withdrawal chain uncertainty, withdrawal reorg,
and a manual request.

## Evidence producers

```mermaid
flowchart LR
    Receipt["Payment receipt tracker"] --> PaymentState["Payment requires reconciliation"]
    Tx["Transaction recovery"] --> PaymentState
    Indexer["Canonical-chain indexer"] --> DomainState["Reorged/reversed domain state"]
    PaymentState --> Manual["Authorized operator opens payment case"]
    DomainState --> Manual
    Withdrawal["Withdrawal tracker/reorg handler"] --> Cases["Withdrawal case"]
    Manual --> Cases
    Cases --> Actions["Append-only human actions"]
    Actions --> Read["Console, Agent and MCP read models"]
```

- Payment receipt tracking moves timeout/revert outcomes to a payment state that requires
  reconciliation and records Outbox evidence; it does not create the case row.
- Transaction recovery preserves `BROADCAST_UNKNOWN` when hash and nonce evidence conflict, and the
  payment submission service can mark the payment as requiring reconciliation.
- The chain indexer detects orphaned payment, deposit, or withdrawal evidence and invokes each
  domain's deterministic recovery path.
- Withdrawal tracking and reorg handling open cases for uncertain outcomes while preserving frozen
  funds.
- An authorized operator explicitly opens the single payment case through
  `/api/v1/payments/{paymentId}/reconcile`.

Deposits do not reference `ReconciliationCase` in V1 because a case must reference a payment or a
withdrawal. A deposit with incomplete accounting evidence can enter `RECONCILIATION_REQUIRED`, but
its investigation remains on the deposit, chain-event, and ledger evidence surfaces rather than the
case-action API. This is an explicit model limitation, not an automatic repair path.

## Current scheduling semantics

V1 does **not** implement a general periodic scanner that compares every database record with every
chain record. Scheduling is attached to the evidence-producing subsystems: payment receipt tracking,
withdrawal tracking, and canonical-chain indexing. These workers update specific domain states;
withdrawal flows may create cases directly, while payment cases are opened explicitly by an
authorized operator. Operators can list and act on existing cases through
`/api/v1/reconciliation-cases`.

This distinction matters operationally: the presence of a case system does not imply autonomous
global repair or independent asset reconciliation.

## Idempotency and safety

- A uniqueness rule prevents multiple simultaneous open cases for the same aggregate.
- Repeated chain logs and events are deduplicated before they create business effects.
- Withdrawal reorg restoration and deposit reversal journals are independently idempotent.
- Operator actions follow an explicit transition table and are append-only.
- Case resolution can close a payment's reconciliation state, but case actions never invoke signing,
  broadcasting, ledger posting, or withdrawal replacement.

The console, read-only Agent tools, and MCP adapter expose case evidence under the same tenant and
role checks as the REST API. They do not expand the case's authority.
