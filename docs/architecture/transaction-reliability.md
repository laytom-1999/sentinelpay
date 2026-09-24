# Transaction reliability

SentinelPay uses a durable operation/attempt model so process restarts and uncertain RPC responses do
not erase the distinction between intended work, signed evidence, and a confirmed chain outcome.

## Durable model

`TransactionOperation` is the stable business intent. It binds the aggregate, operation type,
chain, signer, destination, value, calldata, and an immutable intent hash. Payment approval,
`PaymentRouter`, ordinary ERC20 withdrawal, and safe ERC20 withdrawal operations use the same
runtime.

`NonceReservation` owns one `(chain, signer, nonce)` for one operation. PostgreSQL locks the signer's
nonce state, initializes it from the network pending nonce, allocates the greater durable/network
value, and advances the stored counter atomically. Unique constraints prevent two operations from
owning the same nonce and prevent one operation from acquiring multiple reservations.

`TransactionAttempt` is append-only evidence for one prepared, signed, broadcast, or replacement
attempt. It stores sequence, replacement linkage, fee fields, prepared hash, raw signed bytes, local
transaction hash, provider evidence, status, and failure data. A replacement is a new linked attempt
under the same operation and nonce; it does not overwrite the earlier attempt.

`PreparedTransaction` carries the exact chain request. The runtime persists a `PREPARED` attempt,
then signs, then persists the raw bytes and locally computed hash as `SIGNED`, and only then calls an
RPC provider. This ordering is the central crash-recovery invariant.

## Lifecycle

```mermaid
stateDiagram-v2
    [*] --> PREPARED: persist intent and fee fields
    PREPARED --> SIGNED: sign and persist raw bytes
    SIGNED --> BROADCAST_ACCEPTED: provider accepts or already knows tx
    SIGNED --> BROADCAST_UNKNOWN: all sends fail by transport
    BROADCAST_UNKNOWN --> BROADCAST_ACCEPTED: evidence or exact rebroadcast
    BROADCAST_ACCEPTED --> CONFIRMED: successful receipt
    BROADCAST_UNKNOWN --> CONFIRMED: receipt discovered during recovery
    CONFIRMED --> FINALIZED: confirmation threshold reached
    PREPARED --> REJECTED: deterministic preparation/simulation failure
    SIGNED --> REJECTED: semantic RPC rejection
    BROADCAST_ACCEPTED --> DROPPED: explicit evidence-based classification
    CONFIRMED --> REORGED: receipt block becomes noncanonical
    FINALIZED --> REORGED: receipt block becomes noncanonical
```

Operation status follows its current attempt. The attempt enum retains `PREPARED`, `SIGNED`,
`BROADCAST_ACCEPTED`, `BROADCAST_UNKNOWN`, `CONFIRMED`, `FINALIZED`, `REJECTED`, `DROPPED`, and
`REORGED`; the operation represents terminal rejection as `FAILED`.

## Preparation, simulation, and signing

`Web3jChainGateway` estimates gas and applies a bounded margin or configured fallback. It builds
EIP-1559 fee fields within configured caps. Safety-sensitive calls are simulated with `eth_call` at
a pinned current block. Signing is local and only available when an explicit local/testnet signer and
outgoing-transactions flag are enabled. The RPC provider never receives the private key.

The local transaction hash is calculated from the signed bytes. If a provider returns a different
hash, the runtime rejects that response as inconsistent evidence.

## Broadcast and recovery

The gateway supports one primary and one optional secondary RPC. It sends the same raw transaction
to the bounded provider set. An “already known” response is compatible with acceptance. A semantic
rejection becomes a failed attempt; transport failures from every provider yield
`BROADCAST_UNKNOWN` because the node might have accepted the bytes before the connection failed.

Recovery of a signed or unknown attempt proceeds in evidence order:

1. Look for a receipt using the locally calculated transaction hash.
2. Ask whether a provider knows that transaction.
3. Compare the network pending nonce with the reserved nonce.
4. If the nonce appears consumed without matching evidence, retain the unknown state for
   reconciliation.
5. If evidence shows the nonce is still usable, rebroadcast the exact persisted signed bytes.

No recovery path reconstructs a slightly different transaction under the guise of a retry.

## Replacement

Replacement is an explicit operator action for supported ordinary transactions. It keeps the same
reservation/nonce, links a new attempt to the previous attempt, and requires a bounded fee increase.
The original evidence remains queryable. A safe action cannot use this ordinary replacement path:
changing fees changes its approved payload and therefore requires a new preparation and approval.

## Receipt and finality

A successful receipt provides inclusion evidence. Domain workers move payments or withdrawals into
confirmation states and wait for a configurable number of canonical blocks before finalizing or
settling. Receipt block number and hash are retained for reorg comparison. RPC `safe` or `finalized`
tags are optional evidence in V1, not an alternative state machine.

## Failure scenarios

| Scenario | Protected invariant | V1 behavior |
| --- | --- | --- |
| RPC timeout after broadcast | Never classify uncertainty as failure | Persist `BROADCAST_UNKNOWN`; recover by hash/nonce evidence |
| Unknown result across both providers | Do not double-spend the nonce | Keep the reservation and signed bytes; escalate when evidence is insufficient |
| Replacement transaction | Preserve history and nonce ownership | Append a linked attempt with the same nonce and bounded higher fees |
| Duplicate execution request | One operation per business intent | Reuse the durable operation/reservation; database uniqueness closes races |
| Concurrent nonce allocation | One owner per signer nonce | Lock signer state and enforce unique `(chain, signer, nonce)` |
| Crash before broadcast | Make the exact work restartable | Continue `PREPARED` by signing, or `SIGNED` by sending stored bytes |
| Provider hash mismatch | Do not accept contradictory evidence | Fail the provider response instead of storing its hash as truth |
| Receipt block reorg | Do not retain orphaned success | Mark attempt/domain projection reorged and route through chain recovery |

The runtime intentionally does not implement unbounded automatic repricing or autonomous resubmission.
Unresolved ambiguity belongs in the [reconciliation](reconciliation.md) workflow.
