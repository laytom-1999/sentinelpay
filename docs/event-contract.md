# SentinelPay event contract

All published events use UTF-8 JSON and this envelope:

```json
{
  "eventId": "b8ceaa3a-9848-430b-bf0f-9e9c8bd8d017",
  "eventType": "payment.transaction_submitted.v1",
  "schemaVersion": 1,
  "occurredAt": "2026-07-30T00:00:00Z",
  "aggregate": {"type": "payment_intent", "id": "b8ceaa3a-9848-430b-bf0f-9e9c8bd8d017"},
  "merchantId": "demo-merchant",
  "traceId": "trace-00000001",
  "payload": {}
}
```

`eventType` is versioned. A new type or schema version must preserve compatibility for existing consumers. Event payloads must not contain private keys, access tokens, authorization headers, unredacted prompts, or account credentials. The Java `EventEnvelope` value object enforces this baseline before events are persisted or published.

## Payment timeline evidence

Payment timeline entries are append-only facts. The following chain evidence types are emitted in addition to the existing lifecycle types, so consumers of the older types remain compatible.

| Timeline type | Meaning | Evidence reference |
| --- | --- | --- |
| `CHAIN_EVENT_OBSERVED` | A successful receipt has been observed for the submitted transaction. | Receipt transaction hash and block hash. |
| `FINALITY_REACHED` | The receipt block reached the configured confirmation threshold. | Receipt block hash, observed latest block, and confirmation count. |
| `REORG_DETECTED` | The receipt block is no longer canonical and the payment projection moved to `REORGED`. | Chain ID, orphaned block hash, and common ancestor hash. |

`REORG_DETECTED` does not erase the original submission, receipt, or finality facts. It is a later correction fact, and a replacement transaction requires its own later evidence.

## Funds lifecycle events

Deposit, withdrawal and ledger events reuse the same envelope and are committed to the Outbox in
the same transaction as their state/journal change.

| Aggregate | Versioned wire events |
| --- | --- |
| Deposit | `deposit.detected.v1`, `deposit.credited.v1`, `deposit.reversed.v1` |
| Withdrawal | `withdrawal.requested.v1`, `withdrawal.funds_frozen.v1`, `withdrawal.submission_pending.v1`, `withdrawal.broadcast_unknown.v1`, `withdrawal.confirming.v1`, `withdrawal.settled.v1`, `withdrawal.failed_released.v1`, `withdrawal.reconciliation_required.v1` |
| Ledger | `ledger.journal_posted.v1` |

A duplicate chain event or idempotent request must not publish another logical credit/freeze set.
Reorg, release and settlement are later facts with their own journal references; consumers must not
rewrite or discard earlier messages. The processed-event ledger enforces delivery idempotency by
`event_id`, while aggregate version checks reject stale ordering.
