# SentinelPay 6:21 capstone video

Follow the [local render instructions](../../demo-video/README.md) to create the MP4.
The repository contains the source and captions. No video is currently attached to a GitHub Release.

The target is a 6:21 H.264 video at 1920×1080 and 15 fps.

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

The table follows the original captions (314 Maven tests discovered, 312 executed).
The [2026-08-20 verification report](../test-report.md) records a later Docker run
(323 discovered, 321 executed) and a separate run of the two optional provider checks.

## Recording acceptance checklist

Check each item against the local render before sharing it.

- [ ] Final media is between 5 and 8 minutes with readable 1080p text.
- [ ] Payment, deposit, withdrawal and transaction-finality evidence stay inside the local/testnet boundary.
- [ ] Unknown-result and reorg correction preserve the original nonce, signed bytes, local hash and journal evidence.
- [ ] The video describes Spring AI/pgvector as opt-in and cites a run for any provider success claim.
- [ ] General Agent refusal, read-only MCP and the separate no-model-signer execution boundary are visible.
- [ ] No private key, seed phrase, API key, real email, real wallet or mainnet endpoint appears.
- [ ] Performance numbers say “local baseline, not production capacity.”
- [ ] Video source and supporting docs link back to the capstone, test, performance and clean-room reports.
