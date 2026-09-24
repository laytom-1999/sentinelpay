# Safe Agent execution

SentinelPay implements one narrowly scoped asset-moving workflow: an approval-gated local/testnet
ERC20 transfer backed by the withdrawal ledger and durable transaction runtime. The LLM does not
receive unrestricted signing or asset-execution authority.

The workflow is a deterministic backend API. It is not registered as a copilot tool and is not
exposed by MCP.

## Control flow

```mermaid
flowchart TD
    Draft["LLM or client draft (untrusted)"] --> Validate["Strict request validation"]
    Validate --> Policy["Deterministic SafeActionPolicy"]
    Policy --> Budget["Atomic cumulative-budget reservation"]
    Budget --> Freeze["Create withdrawal and freeze funds"]
    Freeze --> Prepare["Reserve nonce and prepare exact unsigned tx"]
    Prepare --> Simulate["Pinned-block eth_call simulation"]
    Simulate --> Hash["Bind exact payload in approval hash"]
    Hash --> Human["Human approval with TTL"]
    Human --> Gate["Independent SafeActionSignerGate"]
    Gate --> Lease["PostgreSQL one-time execution lease"]
    Lease --> Sign["Sign exact prepared transaction"]
    Sign --> Broadcast["Durable transaction runtime"]
    Broadcast --> Track["Receipt, finality, settlement or reconciliation"]
```

## Draft and policy

`SafeErc20ActionService` treats all draft fields as untrusted. `SafeActionPolicy` must be enabled and
its kill switch must be clear. It rejects EVM chain ID 1 and accepts only `LOCAL` or `TESTNET`
environments. Chain, signer, token, and recipient must all be allow-listed.

The policy applies a single-transfer cap, an atomic cumulative amount budget, gas and EIP-1559 fee
caps, approval TTL, execution-lease duration, and policy version. It validates zero native value and
the exact ERC20 calldata/recipient/amount relationship. A PostgreSQL compare-and-set version protects
state transitions; the cumulative budget update is atomic under concurrency.

The safe-action endpoint uses merchant-scoped idempotency. Repeating the same key and canonical
request returns the existing action; changing the request under that key is rejected.

## Funds reservation and preparation

The action creates a withdrawal through the normal funds service, including the available-to-frozen
ledger journal. It then creates a `SAFE_ERC20_TRANSFER` operation, durably reserves a nonce, estimates
bounded fees/gas, and prepares the exact unsigned transaction. Preparation stops before signing.

Simulation uses `eth_call` at a pinned current block. A successful simulation is evidence about that
specific payload and block; it is not proof that a later broadcast will succeed.

## Exact-payload approval

The approval digest binds the action and operation IDs, merchant, chain, signer, transaction target,
ERC20 recipient and amount, calldata, nonce, gas limit, fee fields, expiry, policy version, and hash
of the exact unsigned payload. A change to any bound field changes the digest.

The human decision applies only to that digest and expires at the recorded TTL. It is not a standing
permission to transfer the same token later or to reprice the transaction.

## Independent signer gate

`SafeActionSignerGate` is called immediately before signing. It requires an approved action (or a
valid expired-lease recovery path), rejects expired approval, compares the current policy version,
revalidates the prepared transaction, and recalculates the exact approval digest. The gate fails if
the stored approval no longer matches the executable bytes.

Ordinary withdrawal submission refuses an operation owned by a safe action. Conversely, safe
execution verifies that the operation belongs to the expected action/withdrawal, uses the safe
operation type, and matches the exact prepared hash. These checks prevent bypass through a more
general endpoint.

## Execution lease and replay protection

Execution acquires a bounded database lease only from `APPROVED`, or reclaims an `EXECUTING` action
whose lease has expired. A unique execution token owns the result transition. Compare-and-set version
checks ensure concurrent callers cannot both acquire the same action.

The transaction operation, nonce reservation, persisted signed bytes, and safe-action idempotency key
provide additional replay protection. A successful call can be resumed as the same durable work; it
cannot be silently turned into a new transfer.

## Replacement and failure semantics

A safe transaction cannot use the ordinary withdrawal replacement endpoint because new fee fields
would invalidate the approval. It needs a new preparation and human approval. After broadcast,
receipt and finality are handled by the normal withdrawal runtime. A known failure may release funds;
an unknown broadcast keeps them frozen; a reorg after settlement restores them to frozen and opens
reconciliation.

The kill switch prevents new policy admission and also fails the policy revalidation performed by the
signer gate for a pending action. It does not erase already persisted chain evidence or pretend that
an already broadcast transaction can be cancelled.

## Relationship to general Agent approvals

`ApprovalService` manages a separate general approval record that the copilot may create for an
existing payment or case. It expires (15 minutes by default), records a human decision, and has no
signing callback. Safe-action approval is part of the exact execution state machine described above;
the two records are not interchangeable.

## Verified attack and fault classes

Automated tests cover disabled policy/kill switch, mainnet rejection, allow-list and amount/fee caps,
payload tampering, policy-version drift, expired approval, concurrent budget reservation, concurrent
execution, stale-lease recovery, idempotency mismatch, endpoint authorization, cross-tenant access,
simulation failure, unknown broadcast, and real Anvil ERC20 execution. See the
[testing guide](../guides/testing.md) for the commands.
