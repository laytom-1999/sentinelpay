# Reorg and chain recovery

SentinelPay treats the canonical EVM chain as revisable evidence. Cursors, block ancestry, event
identity, and domain projections are persisted so a reorganization can be detected and replayed
without inventing a second business event.

## Safe-range scanning

`SafeBlockRangePlanner` calculates a scan head as `latest - confirmationBuffer` and limits each
range to the configured batch size. `SafeChainEventIndexer` resumes from a durable per-chain cursor,
tracks block headers before applying logs, stores chain events idempotently, and advances the cursor
only after the range processors complete.

Each chain event is identified by chain ID, transaction hash, and log index. Replaying the same
canonical log therefore returns the existing observation rather than crediting or projecting it
again.

## Canonical-chain tracking

```mermaid
flowchart TD
    Poll["Poll latest block"] --> Range["Compute confirmation-buffered range"]
    Range --> Header["Load and track each block header"]
    Header --> Parent{"Parent matches canonical tip?"}
    Parent -->|Yes| Logs["Read and process logs"]
    Logs --> Cursor["Commit durable cursor"]
    Parent -->|No| Ancestor["Find common ancestor, bounded to 128 blocks"]
    Ancestor --> Orphan["Mark old blocks and events noncanonical"]
    Orphan --> Project["Apply payment, deposit and withdrawal recovery"]
    Project --> Rewind["Move cursor after common ancestor"]
    Rewind --> Range
```

`CanonicalBlockTracker` compares parent hashes. On mismatch it walks backward by hash to a common
ancestor, up to the implementation's bound of 128 blocks. It marks the displaced branch and its
events noncanonical, installs the replacement headers, and asks the worker to stop the current range.
The cursor is rewound to just after the common ancestor so normal indexing deterministically replays
the replacement branch.

## Domain recovery

`ChainIndexingWorker` coordinates affected projections:

- **Payments:** confirmed or finalized payments whose receipt block is displaced enter `REORGED`;
  related transaction evidence is marked reorged and an Outbox event records the change.
- **Deposits:** an uncredited orphan becomes `REVERSED` without a ledger entry. A credited orphan
  receives a balanced reversal journal. Missing original accounting evidence becomes
  `RECONCILIATION_REQUIRED` rather than an inferred balance edit.
- **Withdrawals:** a confirming or settled receipt on the old branch enters reconciliation. A
  settled withdrawal receives a reorg-restoration journal from clearing back to frozen, not back to
  spendable available balance.

After orphan handling, the worker finalizes deposits whose events are canonical and old enough under
the configured finality threshold.

## Confirmation and finality

The indexer confirmation buffer prevents the most recent blocks from being processed immediately.
Deposits are credited only after their separate finality threshold. Payment and withdrawal workers
also use configured confirmation counts. These delays reduce reorg exposure but do not remove it;
receipt block hashes remain the basis for later invalidation.

## Idempotency and replay

Recovery composes several independent guards:

- canonical block hash continuity identifies branch changes;
- unique chain-event identity prevents duplicate log ingestion;
- deposit identity prevents duplicate accounting;
- ledger journal reference constraints prevent a second reversal/restoration;
- processed-event IDs and aggregate sequence checks protect asynchronous projections;
- append-only timelines and attempts preserve both the old and replacement evidence.

Reorg processing never deletes the historical branch from the application database. It changes its
canonical marker and adds recovery evidence, leaving operators an auditable explanation of the
state transition.

See [deposit flow](deposit-flow.md), [withdrawal flow](withdrawal-flow.md), and
[financial ledger](financial-ledger.md) for the accounting effects.
