# SentinelPay data contract

## Invariants

- Business aggregates and evidence rows use stable identifiers; persisted timestamps are UTC
  `timestamp with time zone` values.
- An inbound EVM address must be `0x` plus 40 hexadecimal characters. It is persisted and compared only as a lower-case canonical address.
- Token quantities are `amount_atomic` plus `token_decimals`; API and event JSON represent both amount and nonce as strings. `float` and `double` are forbidden for money or nonce handling.
- Every payment, transaction operation/attempt, deposit, withdrawal, journal, reconciliation case,
  approval and Agent audit record is tenant-scoped by `merchant_id` or reachable only through a
  tenant-scoped aggregate.
- `(chain_id, signer_address, nonce)` reservations are unique. Signed bytes and the local hash are
  durable before broadcast; replacement appends a linked attempt at the same nonce.
- Every ledger journal is single-asset and debit/credit balanced. Available and frozen balances are
  derived from immutable entries; no mutable balance row is a source of truth.
- Deposit credit is unique by chain event/business key. Reorg correction appends a reversal journal.
  Withdrawal creation atomically persists the aggregate, freeze journal, and Outbox records.
- Timeline, attempt, ledger, reconciliation-action and Agent-audit facts are append-only. Corrections
  create later evidence and never erase the original fact.
- Every general approval has `expires_at > created_at`. A human decision is accepted only before
  expiry; expiry, approval, rejection, and cancellation compete through one pending-only terminal
  transition.

## Idempotency

`Idempotency-Key` is 16–128 visible ASCII characters and is unique per merchant and operation type.
The server hashes a fixed-field-order, whitespace-free UTF-8 canonical request using SHA-256.

| Existing key | Incoming hash | Result |
| --- | --- | --- |
| none | any | create the payment or withdrawal and its atomic side effects |
| same | same | return the original resource; do not create another aggregate, freeze, or Outbox set |
| same | different | `409 IDEMPOTENCY_KEY_REUSED`; leave the original record unchanged |

The database `unique (merchant_id, idempotency_key)` constraint is the final concurrency safeguard. In-memory coordination is only an optimization.

## Storage schema

Flyway V1–V11 is executable across the payment, funds, and Agent module migration locations:

- V1–V6: payment intent/timeline, chain evidence/indexer cursor, Outbox/inbox, reconciliation,
  durable nonce, operation and transaction attempts.
- V7: allow-listed ERC20 assets/deposit addresses, deposits, balanced ledger journals and entries.
- V8: withdrawals, merchant/asset balance locks and withdrawal-to-reconciliation linkage.
- V9: pgvector knowledge chunks, durable Agent audit and durable approval decisions.
- V10: safe ERC20 action, approval evidence, cumulative budget, and one-time execution lease.
- V11: general approval expiry timestamp, legacy-row backfill, invariant check, and pending-expiry index.

The migration set is validated against a real pgvector PostgreSQL container in the default Maven
verification path. See the [capstone evidence map](./capstone-evidence.md) for the strongest
cross-module proofs.
