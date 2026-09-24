# Signing boundary and nonce policy

## Asset and key boundary

SentinelPay is non-custodial. The repository accepts only local Anvil accounts and public testnet
accounts. It does not support mainnet, wallet import, browser-wallet signing, KMS/HSM integration,
or private-key persistence.

`SigningProvider` exposes only the signer type, its public address, and an offline EIP-191 personal
message signature. The default provider is `DisabledSigner`, which has no address and always rejects
signing. `LocalDevSigner` and `TestnetSigner` are created only after the corresponding profile has
valid chain configuration, the outgoing-transactions switch is explicitly true, and
`SENTINEL_SIGNER_PRIVATE_KEY` is present in the process environment.

The private key is never accepted by an API, written to PostgreSQL or a deployment registry, or
included in a log message. The controlled `Web3jChainGateway` constructs and locally signs EIP-1559
transactions from the same process environment key for local/testnet only. Signed raw bytes are
persisted before broadcast because they are required for crash recovery, but they are treated as a
replay-capable secret: they are not returned by any API, trace, metric, or log. This is a reference
implementation boundary, not an HSM/KMS or production custody claim.

## Nonce policy

Every active submission now goes through the Plan 17 transaction runtime. PostgreSQL locks one
`signer_nonce_state` row per `(chainId, signerAddress)`, advances from the greater of its durable next
nonce and the network pending nonce, and enforces a unique
`(chain_id, signer_address, nonce)` reservation. Restarting or horizontally duplicating the
application therefore reuses the operation's existing reservation instead of allocating from a
process-local counter. The older `PendingNonceAllocator` remains only as an isolated unit-tested
utility and is not an application bean or submission path.

Each business operation persists `PREPARED` evidence before signing and `SIGNED` bytes plus the
local Ethereum transaction hash before RPC broadcast. A transport timeout is recorded as
`BROADCAST_UNKNOWN`, never ordinary submission failure. Recovery checks the local hash first and may
then rebroadcast only the exact persisted bytes at the same nonce. An explicit replacement creates a
new append-only attempt linked by `replaces_attempt_id`, uses the same reservation, and must satisfy
the deterministic 12.5% fee bump and absolute caps. There is no automatic replacement. Plan 19
exposes a merchant-scoped withdrawal replacement command only to the local/testnet
`OPS_OPERATOR`; it accepts no nonce, gas, calldata, destination, key, or signed-byte override.

Plan 19 withdrawal submission uses this same runtime with a stable `ERC20_TRANSFER` operation ID.
The API can only create a withdrawal from an allow-listed asset and a persisted atomic freeze; the
runtime builds the standard token `transfer` from that aggregate. `BROADCAST_UNKNOWN` retains the
local hash and frozen ledger position. It never authorizes release, a fresh deduction, another
nonce, or a different payload.

Plan 23 adds a distinct `SAFE_ERC20_TRANSFER` operation type without adding another signer. Its
dedicated API freezes funds, reserves a nonce, persists the exact unsigned transaction and records a
pinned-block `eth_call` before approval. The approval digest binds the action and operation IDs,
chain, signer, token/target, recipient, amount, calldata, nonce, gas/fees, expiry, policy version and
unsigned payload hash. Only the independent signer gate can call `executePrepared` with that exact
hash. Ordinary withdrawal submission and replacement reject safe operations; recovery may only
resume the already-approved persisted attempt and cannot allocate a new nonce or payload.

## Operational rules

- Never paste a real private key, mnemonic, provider token, or funded production address into an
  issue, log, `.env.example`, YAML file, or deployment JSON.
- Treat an RPC URL as sensitive when it embeds a provider credential; expose only its host in
  diagnostics.
- Keep `SENTINEL_OUTGOING_TRANSACTIONS_ENABLED=false` unless testing a controlled local/testnet
  submission path.
- A signer or nonce allocation alone does not authorize an asset movement. Payment and withdrawal
  submission still enforce profile, tenant, role, deterministic policy, and state-machine
  constraints. Any optional Agent asset action must additionally satisfy Plan 23 policy,
  simulation, exact approval and signer-gate rules.
