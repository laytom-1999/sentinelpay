# Payment flow

SentinelPay models a payment as a merchant-scoped intent whose database history and chain evidence
remain distinct. A returned transaction hash is submission evidence, not proof of payment.

## Creation and idempotency

`POST /api/v1/payments` requires an authenticated principal, a concrete merchant scope, and an
`Idempotency-Key`. The service canonicalizes the request into a hash and stores it with the merchant
and key:

- the first request creates the payment, its initial timeline entry, and its Outbox event;
- an identical replay returns the existing result;
- reusing the key with different fields is rejected;
- a database uniqueness constraint is the final concurrent-request safeguard.

Payment persistence and Outbox insertion occur in one `JdbcTransactionManager` unit of work in the
PostgreSQL profile. A committed payment therefore cannot lose its corresponding publication intent.

## State model

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> SUBMISSION_REQUESTED
    SUBMISSION_REQUESTED --> SUBMITTED
    SUBMISSION_REQUESTED --> BROADCAST_UNKNOWN
    SUBMISSION_REQUESTED --> SUBMISSION_FAILED
    BROADCAST_UNKNOWN --> SUBMITTED
    BROADCAST_UNKNOWN --> SUBMISSION_FAILED
    BROADCAST_UNKNOWN --> RECONCILIATION_REQUIRED
    SUBMITTED --> CONFIRMED
    SUBMITTED --> EXPIRED
    CONFIRMED --> FINALIZED
    CONFIRMED --> REORGED
    FINALIZED --> REORGED
    REORGED --> SUBMITTED
    REORGED --> RECONCILIATION_REQUIRED
    SUBMISSION_FAILED --> RECONCILIATION_REQUIRED
    EXPIRED --> RECONCILIATION_REQUIRED
    RECONCILIATION_REQUIRED --> MANUALLY_RESOLVED
```

`FINALIZED` is the successful terminal outcome under normal canonical-chain processing. A later
reorg can still invalidate previously observed evidence, so finalized payments retain their receipt
block identity and can enter `REORGED`.

## Submission boundary

The controlled local/testnet submit endpoint does not accept caller-provided transaction targets,
amount overrides, private keys, or transaction hashes. For an ERC20 payment it executes an approval
operation and then a `PaymentRouter` operation through the durable transaction runtime. Each
operation has one business intent, one nonce reservation, and append-only attempts. Signed bytes are
stored before they are sent to the RPC provider.

If every provider returns a transport failure after broadcast may have happened, the state becomes
`BROADCAST_UNKNOWN`. SentinelPay does not pretend that the transfer failed and does not blindly
allocate a new nonce. Recovery uses receipt, known-transaction, and pending-nonce evidence before an
exact rebroadcast of the stored bytes is considered.

## Receipt, confirmation, and finality

`PaymentReceiptTrackingScheduler` polls submitted payments. A successful receipt first confirms the
payment, then the configured confirmation threshold finalizes it. An EVM revert records failure
evidence; a bounded receipt timeout expires the payment and makes it eligible for operator
reconciliation. Safe/finalized RPC tags may be captured as supporting evidence, but the configured
confirmation count drives the V1 state transition.

## Timeline and event delivery

The payment timeline is append-only and records creation, submission, receipts, confirmation,
finality, failures, reorgs, and operator resolution. Each state-changing service operation also
records a versioned Outbox event.

`PollingOutboxPublisher` uses durable claims, publishes at least once, and marks a row complete only
after the publisher acknowledges success. Consumers use `processed_event` for event-ID
deduplication. They reject and audit out-of-order aggregate sequences rather than applying them
silently.

## Failure recovery

Recovery is evidence-driven:

| Condition | Behavior |
| --- | --- |
| Duplicate create request | Return the original result when the canonical hash matches |
| Publisher interruption | Unpublished/expired claimed Outbox rows are retried |
| Duplicate broker event | Consumer records a duplicate outcome and skips the projection |
| RPC timeout after send | Preserve `BROADCAST_UNKNOWN`; inspect durable attempt evidence |
| Receipt timeout or revert | Preserve failure evidence and open/allow an audited case |
| Canonical-chain reorg | Mark affected projection reorged and deterministically rescan |

See [transaction reliability](transaction-reliability.md), [reorg recovery](reorg-recovery.md), and
[reconciliation](reconciliation.md) for those mechanisms.
