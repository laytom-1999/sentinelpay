# Safe ERC20 execution Agent

SentinelPay implements one asset-moving reference workflow: `ERC20_TRANSFER` on an explicitly
configured local chain or public testnet. It is disabled by default, is not registered as a generic
Agent/MCP tool, and must not be used with mainnet, real customer funds, or a production custody
wallet.

## Security flow

1. Treat model output as an untrusted draft. `SafeActionDraftParser` rejects unknown fields, so a
   model cannot add calldata, nonce, key-export, or approval-bypass instructions.
2. Apply deterministic policy outside the model: active profile, mainnet prohibition, chain,
   signer, token and recipient allow-lists, kill switch, single and cumulative amount caps, gas/fee
   caps, and approval TTL.
3. Reuse the withdrawal service to freeze the ledger amount. The transaction runtime reserves a
   nonce and persists an exact EIP-1559 unsigned ERC20 `transfer`; it does not sign or broadcast.
4. Run `eth_call` at a recorded block. A revert cannot enter approval and is not retried against a
   second provider as though it were a transport failure.
5. Present the exact approval digest to an `APPROVER`. The digest binds action and operation IDs,
   chain, signer, token target, recipient, amount, calldata, nonce, gas/fees, expiry, policy version,
   and the persisted unsigned-payload hash.
6. An `OPS_OPERATOR` requests execution. The independent signer gate re-evaluates current policy,
   kill switch, expiry, every prepared field, and the approval digest. PostgreSQL then consumes a
   one-time execution lease before the existing withdrawal/transaction runtime can sign.

The normal withdrawal `submit` and `replace` endpoints refuse a prepared safe-action operation.
The generic Agent tool registry remains evidence-only except for creating non-executing approval
records; it cannot reach this signer gate.

## HTTP sequence

All requests require a single concrete merchant scope. Creation also requires `Idempotency-Key`.

```text
POST /api/v1/safe-actions/erc20-transfers       OPS_OPERATOR
GET  /api/v1/safe-actions/erc20-transfers/{id} any funds reader
POST /api/v1/safe-actions/erc20-transfers/{id}/approval   APPROVER
POST /api/v1/safe-actions/erc20-transfers/{id}/execution  OPS_OPERATOR
```

The approval request body is:

```json
{"approvalPayloadHash":"<64-character SHA-256 digest returned by creation>"}
```

Execution accepts no transaction body or caller-provided override. Replaying a completed execution
returns the stored outcome and does not sign or broadcast again.

## Configuration

`application.yml` keeps `sentinelpay.safe-action.enabled=false`. The local and testnet example
profiles show every required allow-list and cap. Both the normal outgoing-chain flag and the
safe-action flag must be enabled, and the signer still comes only from the environment-backed
signing provider. No private key is accepted by this API or persisted in safe-action evidence.

The cumulative cap is a conservative lifetime reservation per merchant, token, and policy version.
Failed/expired drafts do not automatically return that budget. This limits repeated probing and
requires an explicit policy-version review to reset a demo budget.

## Evidence and limitations

`safe_erc20_action` stores the complete bounded action snapshot, simulation evidence, approver and
executor identities, exact hashes, lease, outcome, and failure code. `transaction_operation`,
`transaction_attempt`, withdrawal, ledger journal, receipt, and reconciliation tables retain the
chain and accounting evidence. Raw signed bytes and secret material are not returned by the safe
action API.

This is a portfolio-grade reference implementation, not a custody system. Expired pre-approved
actions fail closed and keep funds/nonce evidence reserved for operator investigation; automatic
nonce cancellation, automated replacement/repricing, rejection cleanup, HSM/MPC custody, and
production policy administration are intentionally out of scope. Any replacement must be modeled
as a new payload and approval; the existing replacement endpoint rejects safe actions.
