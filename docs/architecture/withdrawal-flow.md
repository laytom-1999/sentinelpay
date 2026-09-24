# Withdrawal and settlement

SentinelPay reserves merchant funds before constructing an ERC20 transfer and keeps the reservation
frozen whenever the chain result is unknown. Settlement happens only after a successful canonical
receipt reaches the configured confirmation threshold.

## Normal flow

```mermaid
flowchart TD
    Request["Authenticated idempotent request"] --> Policy["Validate merchant, asset, destination and amount"]
    Policy --> Freeze["Lock balance and append WITHDRAWAL_FREEZE"]
    Freeze --> Prepare["Create operation and reserve nonce"]
    Prepare --> Simulate["Estimate and simulate transaction"]
    Simulate --> Sign["Sign locally and persist raw bytes"]
    Sign --> Broadcast["Broadcast through bounded RPC set"]
    Broadcast --> Receipt{"Receipt outcome"}
    Receipt -->|Successful| Confirm["CONFIRMING"]
    Confirm --> Finality["Wait canonical confirmations"]
    Finality --> Settle["Append WITHDRAWAL_SETTLEMENT"]
    Receipt -->|Known failure| Release["Append WITHDRAWAL_RELEASE"]
    Receipt -->|Unknown| Unknown["BROADCAST_UNKNOWN; keep frozen"]
    Unknown --> Reconcile["Evidence recovery or reconciliation"]
```

## Request and freeze

`POST /api/v1/withdrawals` requires merchant authorization and `Idempotency-Key`. The canonical
request hash prevents the key being reused for a different token, destination, or amount.
`WithdrawalPolicy` requires an enabled registry asset, rejects chain ID 1, enforces a positive
configured amount cap, and rejects the zero address. Ordinary withdrawals do not use the safe-action
recipient allow-list. In a database transaction, `WithdrawalService` locks the relevant balance,
verifies available funds, creates the withdrawal, and appends a balanced `WITHDRAWAL_FREEZE` journal
from available to frozen.

The freeze precedes chain submission. Concurrent requests therefore cannot spend the same available
amount merely because neither transaction is mined yet.

## Transaction execution

Ordinary submission creates an `ERC20_TRANSFER` operation and delegates nonce allocation,
preparation, signing, broadcast, and recovery to the durable transaction runtime. A safe action uses
`SAFE_ERC20_TRANSFER`, but prepares an exact unsigned transaction and stops before signing until the
separate approval and signer gate succeed.

The withdrawal lifecycle is `REQUESTED`, `FUNDS_FROZEN`, `SUBMISSION_PENDING`,
`BROADCAST_UNKNOWN`, `CONFIRMING`, `SETTLED`, `FAILED_RELEASED`, or
`RECONCILIATION_REQUIRED`.

## Receipt and settlement

The scheduled withdrawal tracker polls attempts with outstanding chain outcomes. A successful
receipt moves the withdrawal to `CONFIRMING`; once canonical confirmations reach the threshold, a
`WITHDRAWAL_SETTLEMENT` journal moves the amount from merchant frozen to asset clearing and the
withdrawal becomes `SETTLED`.

A deterministic preparation failure or failed receipt can append `WITHDRAWAL_RELEASE`, moving the
amount from frozen back to available and producing `FAILED_RELEASED`. Transport uncertainty is not
a deterministic failure: `BROADCAST_UNKNOWN` retains the frozen balance while the runtime searches
for the local hash and nonce evidence.

## Replacement

The operations endpoint supports explicit replacement for eligible ordinary withdrawals. A
replacement keeps the same reserved nonce, appends a linked attempt, and uses a bounded fee
increase. It does not erase or edit the first attempt. Automatic, unbounded repricing is not part of
V1.

Safe-action attempts cannot use this route because a fee change alters the exact payload approved by
the human. They require a newly prepared action and approval.

## Reorg recovery

If a confirming receipt becomes noncanonical, the withdrawal enters reconciliation and the frozen
amount remains reserved. If a settled receipt becomes noncanonical, the service appends one
`WITHDRAWAL_REORG_RESTORE` journal from clearing to frozen and opens a case. It never restores the
amount directly to available while the possible on-chain transfer remains uncertain.

## Reconciliation boundary

Missing receipt evidence, a consumed nonce without a matching transaction, or a receipt reorg is
represented as a case linked to the withdrawal. Case actions document investigation; they do not
sign, resubmit, settle, release, or otherwise move assets. Asset movement stays in deterministic
withdrawal and ledger services.

Migration `V8__withdrawal_freeze_and_settlement.sql` defines withdrawal state, timeline, journal
types, and reconciliation linkage. See [transaction reliability](transaction-reliability.md),
[financial ledger](financial-ledger.md), and [Safe Agent execution](../security/safe-agent-execution.md).
