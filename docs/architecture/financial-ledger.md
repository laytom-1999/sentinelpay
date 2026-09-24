# Financial ledger

The SentinelPay ledger is append-oriented accounting truth, not a set of direct balance updates.
Every funds movement is expressed as a balanced `LedgerJournal` containing immutable
`LedgerEntry` rows. `AssetBalance` is a projection derived exclusively from those entries.

## Accounts and balances

The V1 account model has three types:

| Account | Scope | Meaning |
| --- | --- | --- |
| `ASSET_CLEARING` | Asset-level system account | Counterparty for on-chain inflow/outflow accounting |
| `MERCHANT_AVAILABLE` | Merchant and asset | Amount available for a new withdrawal |
| `MERCHANT_FROZEN` | Merchant and asset | Amount reserved for a withdrawal that is not finally settled |

Amounts are arbitrary-precision integer atomic units. Merchant accounts always carry a merchant
identity; the clearing account does not. The JDBC balance projection locks relevant balance state
when a withdrawal is created and rejects an operation that would produce a negative balance.

## Journal invariant

For every journal and asset:

```text
sum(debit atomic units) == sum(credit atomic units)
```

Java constructors validate entry shape and balance. Migration
`V7__funds_ledger_and_erc20_deposit.sql` adds a deferred PostgreSQL constraint trigger that verifies
the complete journal at transaction end. Application validation provides early feedback; the
database invariant closes bypass and concurrency gaps.

Journals and entries are inserted, not updated to rewrite history. A correction is another journal
that references the original where the schema requires it.

## Posting matrix

| Journal type | Debit | Credit | Meaning |
| --- | --- | --- | --- |
| `DEPOSIT_CREDIT` | Asset clearing | Merchant available | A canonical, final deposit becomes spendable |
| `DEPOSIT_REVERSAL` | Merchant available | Asset clearing | A credited deposit's block becomes noncanonical |
| `WITHDRAWAL_FREEZE` | Merchant available | Merchant frozen | Funds are reserved before chain submission |
| `WITHDRAWAL_RELEASE` | Merchant frozen | Merchant available | A deterministically failed withdrawal releases its reservation |
| `WITHDRAWAL_SETTLEMENT` | Merchant frozen | Asset clearing | A canonical, final withdrawal consumes the reservation |
| `WITHDRAWAL_REORG_RESTORE` | Asset clearing | Merchant frozen | A settled receipt is orphaned; value returns to investigation hold |

The reorg restoration deliberately credits **frozen**, not **available**. Chain outcome is uncertain,
so making the value spendable could fund a duplicate withdrawal.

## Deposit accounting

An allow-listed ERC20 transfer to a registered deposit address is observed first and credited only
after canonical finality. The deposit stores the credit journal ID. A reorg before credit needs no
accounting entry; a reorg after credit appends exactly one reversal journal. If the expected original
journal cannot be proven, the deposit moves to reconciliation instead of mutating a balance.

## Withdrawal accounting

Withdrawal creation uses merchant-scoped idempotency and an atomic lock/check/freeze transaction.
The freeze happens before transaction preparation. A known failure can append a release. A final
successful receipt appends settlement. An unknown broadcast never releases funds automatically.
After a settlement reorg, restoration returns the amount to frozen while an operator investigates.

## Audit and query surface

The API exposes balances, journal headers, and journal entries as read-only evidence. Deposit and
withdrawal records link their lifecycle to the corresponding journals. The ledger contains no
method that treats a cached `available` number as primary truth; balance is the signed sum of
immutable credit and debit entries.

## Scope

This is a focused ERC20 merchant ledger, not a general-purpose accounting platform. It does not
model fiat settlement, fees, exchange rates, tax lots, trading positions, or cross-chain netting.
Its invariants cover the deposit and withdrawal paths implemented in V1.
