# SentinelPay Threat Model

**Status:** Capstone baseline
**Last reviewed:** 2026-08-12

## Assets to protect

- Test-account private keys and any future RPC/model credentials.
- Payment intent, transaction, event, reconciliation, approval, and safe-action records.
- Tenant boundaries between merchants and operations users.
- Operator trust in chain status, Agent explanations, and audit history.

## Scope and non-goals

SentinelPay is a local/testnet portfolio project. It does not custody assets, submit mainnet transactions, certify compliance, or give investment advice.

## Threats and baseline mitigations

| Threat | Implemented mitigation | Residual boundary |
| --- | --- | --- |
| Credential committed to Git/release | ignored local config and key files, environment-only secrets, commit-exact archive inspection | high-confidence pattern checks do not replace dedicated secret-scanning products |
| Unsafe signing or payload override | default submission disabled; local/testnet profile gate; persisted aggregate builds payload; no caller nonce/gas/calldata/key override | local process signer is not production custody |
| Duplicate request, message or deposit | PostgreSQL unique constraints/row locks, canonical request hash, Outbox/inbox ledger, chain event and journal business keys | recovery depends on PostgreSQL availability |
| Nonce collision or ambiguous broadcast | durable signer/nonce reservation, PREPARED/SIGNED attempts, local hash, exact-byte recovery, append-only replacement | no unbounded automatic replacement or provider quorum |
| Ledger overdraft or reorg correction | balanced journals, derived available/frozen, balance lock, finality credit/settlement, append-only reversal/restore | no mainnet asset or accounting certification claim |
| Cross-merchant data access | issuer/audience-validated JWT or local fixture identity, bounded claim mapping, actor-derived merchant scope, service authorization, scoped repositories/tools, non-disclosing not-found behavior | Resource Server is implemented, but external IdP governance and local fixture tokens are not an IAM operations solution |
| LLM injection or invalid tool arguments | instruction/evidence separation, typed output, read-only allow-list, schema/RBAC/tenant validation, persistent bounded audit | external model output remains untrusted and can be wrong |
| LLM asset movement | Spring AI internal tool execution disabled; general Agent tools have no signing/broadcasting; the sole safe ERC20 draft is inert until deterministic policy, pinned-block simulation, exact human approval and an independent signer gate all pass | reference workflow is local/testnet only and is not production custody |
| MCP capability escalation or DNS rebinding | immutable four-tool read-only allow-list, strict schemas, bearer-derived principal, loopback bind plus `Host`/`Origin` validation, timeout/result bounds, fail-closed audit | local development endpoint only; no public production deployment claim |
| Sensitive data in logs/audit | no raw credential/prompt persistence; question SHA-256 digest, bounded metadata, low-cardinality metrics | operators must still protect infrastructure logs and environment variables |

## Residual risks

- Testnet RPC providers can be unavailable or inconsistent; Anvil is the required reproducible path.
- A local development signer is intentionally unsuitable for production custody.
- LLM answers can be wrong even with retrieval; answers must distinguish facts, inference, and recommendations.
- This project does not replace a formal smart-contract audit, penetration test, or compliance review.
- The release inspection is a portfolio hygiene gate, not proof that all possible secret formats are absent.

## Security invariants

1. The repository must contain no private keys, seed phrases, real tokens, or real customer data.
2. Only `FINALIZED` represents a completed payment; obtaining a transaction hash is insufficient.
3. AI may query evidence and propose one untrusted ERC20 draft, but may not approve, sign, broadcast, transfer, or autonomously change financial state.
4. All security-relevant state transitions must be traceable through immutable timeline or audit records.
5. MCP descriptions and outputs are untrusted evidence; they cannot grant authority, add tools, or
   enter approval, signing, broadcasting, or asset-movement paths.
