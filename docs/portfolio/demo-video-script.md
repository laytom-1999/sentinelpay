# SentinelPay 6:21 capstone video

**Final media:** rendered from the [`demo-video`](../../demo-video/README.md) project and distributed
as a GitHub Release asset rather than tracked in the repository.

**Format:** 1920×1080, H.264, 15 fps, 6:21

**Audio:** silent cut with 33 timed Chinese caption cues; 真人配音是可选后续增强，不是本版验收条件。

**Safety:** local Anvil and simulated ERC20 only; no real key, wallet, account or mainnet evidence.

This is the final Plans 17–23 engineering evidence sequence. Real tracked browser screenshots are used
for payment, finality, reconciliation and observability. Ledger, recovery, safe-action and MCP screens
are explicitly evidence diagrams based on repository code and reports, not fabricated product UI.

| Time | Scene | Evidence focus |
| --- | --- | --- |
| 0:00–0:25 | Purpose and boundary | local/testnet, simulated assets, no custody/mainnet/production claim |
| 0:24–0:59 | Architecture | modular monolith, PostgreSQL consistency, adapter boundaries, read-only MCP |
| 0:58–1:33 | Idempotent payment | tracked local browser evidence, same payment ID, fail-closed conflict semantics |
| 1:32–2:12 | Transaction finality | approval/payment operations, receipt, confirmations, canonical finality |
| 2:11–3:01 | Ledger and funds | finality-gated deposit, available/frozen withdrawal journals, reorg correction |
| 3:00–3:45 | Recovery | `BROADCAST_UNKNOWN`, same-byte recovery, no new nonce, reorg and Outbox |
| 3:44–4:34 | Safe ERC20 action | draft, policy, pinned simulation, exact approval, signer gate and one-time lease |
| 4:33–5:18 | Agent backend and MCP | 65/65 offline evaluation, scoped pgvector evidence, four read-only MCP tools, real-provider skip |
| 5:17–5:47 | Operations | tracked Grafana screenshot, six drills, trace and business-state boundary |
| 5:46–6:21 | Verification | Maven 314/312, Agent 65/65, MCP 8/8, Foundry 8/8 and local k6 limits |

Post-recording evidence: on 2026-08-20 the two real-provider RAG/tool smoke tests passed against
Alibaba Cloud Model Studio. The table remains unchanged because it describes the already-rendered
video; see the current [verification report](../test-report.md) for the later 323/321 Docker gate.

## Recording acceptance checklist

- [x] Final media is between 5 and 8 minutes with readable 1080p text.
- [x] Payment, deposit, withdrawal and transaction-finality evidence stay inside the local/testnet boundary.
- [x] Unknown-result and reorg correction preserve the original nonce, signed bytes, local hash and journal evidence.
- [x] Spring AI/pgvector is described as opt-in; no external-provider success is claimed without a real run.
- [x] General Agent refusal, read-only MCP and the separate no-model-signer execution boundary are visible.
- [x] No private key, seed phrase, API key, real email, real wallet or mainnet endpoint appears.
- [x] Performance numbers say “local baseline, not production capacity.”
- [x] Video source and supporting docs link back to the capstone, test, performance and clean-room reports.

**Historical V1 recording:** 1920×1080, H.264, 6:24. It is retained in the V1 archive for the
original payment/failure/UI walkthrough and is not part of the public release tree.
