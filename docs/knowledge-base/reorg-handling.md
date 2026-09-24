---
title: Reorg handling
version: 1
effective: 2026-08-04
source: docs/runbook.md
chains: [31337, 84532]
---

# Reorg handling

A reorganization means a previously canonical block is orphaned. The indexer detects it when a new
block's parent hash does not match the stored canonical block hash.

- The cursor rewinds to the common ancestor; orphaned blocks and non-canonical events are kept as evidence, never silently deleted.
- Payments whose receipt block was orphaned move to `REORGED`; the timeline keeps both the old and the new block references.
- A `REORGED` payment either gets replacement evidence from a bounded rescan or becomes `RECONCILIATION_REQUIRED`.

An operator must never flip a `REORGED` payment back to a successful state by hand. Either the
rescan provides canonical evidence or a reconciliation case decides the outcome.
