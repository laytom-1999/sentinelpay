---
title: Transaction lifecycle
version: 1
effective: 2026-08-04
source: docs/architecture.md
chains: [31337, 84532]
---

# Transaction lifecycle

One payment submission produces one controlled ERC-20 approval plus one PaymentRouter `pay` call.
The system records the transaction hash, signer, nonce, block number, and block hash as immutable
evidence in `chain_transaction`.

1. Submission: the gateway returns a transaction hash; without it the payment cannot be `SUBMITTED`.
2. Receipt tracking: the receipt proves execution. A missing receipt past the timeout expires the payment; a reverted receipt never finalizes it.
3. Confirmation: confirmations are `latest_block - receipt_block + 1`. Below the threshold the payment stays `CONFIRMED`.
4. Finality: reaching `finality-confirmations` moves the payment to `FINALIZED` and records the block evidence.

A receipt is a local fact; finality is a threshold decision. Neither justifies resubmitting a
transaction. Retries are reconciliation actions requiring human approval.
