# Deposit flow

SentinelPay credits only allow-listed ERC20 transfers that target a registered merchant deposit
address and survive the configured canonical-chain finality window.

## Sequence

```mermaid
sequenceDiagram
    participant EVM as EVM chain
    participant Indexer as SafeChainEventIndexer
    participant Deposit as DepositService
    participant Store as PostgreSQL
    participant Ledger as Ledger

    EVM-->>Indexer: ERC20 Transfer log
    Indexer->>Store: Track canonical block and idempotent chain event
    Indexer->>Deposit: Observe token, recipient, amount, tx/log identity
    Deposit->>Store: Validate asset and address; save DETECTED/CONFIRMING
    loop Later canonical scans
        Indexer->>Deposit: Finalize eligible deposits
        Deposit->>Store: Recheck canonical event and finality
    end
    Deposit->>Ledger: Append balanced DEPOSIT_CREDIT journal
    Ledger->>Store: Clearing debit / merchant available credit
    Store-->>Deposit: Derived available balance
    opt Deposit block becomes noncanonical
        Indexer->>Deposit: Reverse orphaned deposit
        Deposit->>Ledger: Append one DEPOSIT_REVERSAL journal
        Ledger->>Store: Merchant available debit / clearing credit
    end
```

## Admission checks

The indexer passes normalized ERC20 transfer evidence to `DepositService`. The service accepts an
observation only when:

- the asset registry contains an enabled record for the chain and token;
- the recipient is an enabled registered deposit address for a merchant;
- the amount is greater than zero;
- the chain/transaction/log identity has not already created the deposit.

The registry is fixed configuration/data for the V1 demonstration. A transfer to an arbitrary
address or from an unknown token is not interpreted as merchant funds.

## Lifecycle

`Deposit` uses `DETECTED`, `CONFIRMING`, `CREDITED`, `REVERSED`, and
`RECONCILIATION_REQUIRED`.

Detection does not change a balance. A canonical event remains `CONFIRMING` until its block is old
enough under the configured finality threshold. At finality, `DepositService` appends one
`DEPOSIT_CREDIT` journal and records its ID on the deposit. The derived merchant-available balance
then reflects the credit.

## Reorg behavior

If the event becomes noncanonical before credit, the deposit becomes `REVERSED` with no journal.
If it becomes noncanonical after credit, the service appends one balanced `DEPOSIT_REVERSAL` journal
that references the original credit. Database uniqueness and the stored journal link make replay
idempotent.

If the deposit says it was credited but the required accounting reference cannot be established,
the service chooses `RECONCILIATION_REQUIRED`. It does not synthesize a balance correction from
incomplete evidence.

## Persistence and evidence

Migration `V7__funds_ledger_and_erc20_deposit.sql` defines the asset registry, deposit-address
registry, deposit, journal, entry, and balance projection tables plus the balanced-journal trigger.
API endpoints under `/api/v1/deposits`, `/api/v1/balances`, and `/api/v1/ledger/journals` expose the
merchant-scoped result.

See [reorg recovery](reorg-recovery.md) and [financial ledger](financial-ledger.md).
