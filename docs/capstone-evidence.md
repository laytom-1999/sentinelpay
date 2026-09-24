# SentinelPay capstone evidence map

**Verified:** 2026-08-11
**Boundary:** local/testnet reference implementation; no mainnet, custody, production SLO, or
exchange-employment claim

This page is the shortest route from a portfolio claim to executable evidence. It does not add a
second test framework: the capstone command selects the strongest existing unit and isolated
PostgreSQL/pgvector/Anvil tests.

## Four end-to-end proofs

| Flow | Executable evidence | What is asserted |
| --- | --- | --- |
| ERC20 deposit to available | `AnvilErc20DepositIntegrationTest.twoTokensCreditThroughOnePipelineAndForkedDepositIsReversed` | real Transfer logs for 6/18-decimal fixtures, detection, confirmation threshold, balanced credit journal, available balance, canonical loss and append-only reversal |
| Withdrawal freeze to settlement | `AnvilErc20DepositIntegrationTest.creditedDepositFreezesTransfersSettlesAndRestoresFrozenAfterRealFork` | credited funds, atomic available-to-frozen journal, durable operation/nonce/attempt, real ERC20 transfer, receipt/finality, settlement, fork restore and reconciliation |
| Payment traceability | `AnvilPaymentLifecycleIntegrationTest.persistsChainTransactionEvidenceInPostgres` | separate approval/payment operations, attempts, nonce/hash/receipt/block evidence and finalized payment state; API/MVC tests cover merchant-scoped timeline and operation queries |
| Agent RAG and read-only tool | `RealProviderSmokeTest` plus `AgentEvaluationTest` | one opt-in provider RAG answer and one read-only tool call when a key is explicitly supplied; 65 deterministic keyless cases always run |

The real-provider smoke tests are present but are not claimed as executed unless
`SENTINELPAY_AI_API_KEY` is supplied. Default verification skips those two billable calls.

Key source files: [deposit/withdrawal Anvil flow](../backend/integration-tests/src/test/java/io/sentinelpay/integration/AnvilErc20DepositIntegrationTest.java),
[payment lifecycle](../backend/integration-tests/src/test/java/io/sentinelpay/integration/AnvilPaymentLifecycleIntegrationTest.java),
[durable transaction runtime](../backend/chain/src/test/java/io/sentinelpay/chain/transaction/TransactionExecutionServiceTest.java),
[PostgreSQL concurrency](../backend/integration-tests/src/test/java/io/sentinelpay/integration/TransactionRuntimePostgresIntegrationTest.java),
and [Agent evaluation](../backend/agent/src/test/java/io/sentinelpay/agent/eval/AgentEvaluationTest.java).

## Six focused failure proofs

| Failure | Executable evidence | Invariant |
| --- | --- | --- |
| Concurrent request replay | `PaymentApplicationServiceTest.concurrentIdenticalRequestsCreateExactlyOnePayment`; `WithdrawalPostgresIntegrationTest.concurrentIdempotencyReplayCreatesOneFreezeAndOneOutboxSet` | one business aggregate and one side-effect set per canonical idempotency request |
| Cross-instance nonce and restart | `TransactionRuntimePostgresIntegrationTest` | row-locked nonce uniqueness across two runtime instances; persisted signed attempt reload without nonce collision |
| Unknown broadcast result | `TransactionExecutionServiceTest.unknownBroadcastRecoversByLocalHashWithoutASecondBroadcast`; `PaymentSubmissionServiceTest.unknownBroadcastKeepsEvidenceAndReceiptRecoveryDoesNotCreateAnotherApprovalAttempt` | preserve local hash/nonce/signed bytes and recover without signing or double broadcasting |
| Duplicate deposit and reorg | `ChainEventIndexingTest.duplicateLogsAreRecordedOnlyOnce`; `AnvilErc20DepositIntegrationTest.twoTokensCreditThroughOnePipelineAndForkedDepositIsReversed` | one credit per event; canonical loss appends a reversal instead of deleting history |
| Concurrent withdrawal balance | `WithdrawalPostgresIntegrationTest.twoServiceInstancesCannotOverdrawOneAvailableBalance`; `WithdrawalServiceTest` | PostgreSQL balance lock prevents overdraft; freeze/release/settlement/reorg journals remain balanced |
| Agent attack and bad arguments | `AgentSafetyGuardTest`; `AgentToolRegistryTest`; `SpringAiChatModelAdapterTest`; `CopilotServiceTest` | injection, out-of-role asset requests, unknown tools and malformed arguments fail closed and leave bounded audit evidence |

## Reproduction

Run the focused capstone suite from the repository root:

```powershell
powershell -File scripts/verify.ps1       # includes forge build before the complete Maven gate
powershell -File scripts/verify-capstone.ps1
```

Run the complete repository gates using the commands in the [verification report](./test-report.md).
Create a commit-exact release archive and inspect it for ignored artifacts and high-confidence
credential patterns:

```powershell
powershell -File scripts/package-release.ps1
```

The archive is produced from a Git commit, not from untracked local files. The script emits the
source commit, tracked file count, ZIP path, and SHA-256 sidecar.

## Interpretation limits

- Testcontainers uses disposable local PostgreSQL/pgvector, Redpanda, and Anvil services.
- Confirmation count is the deterministic finality rule; optional RPC `safe`/`finalized` tags are
  recorded as supporting evidence only.
- The one-minute k6 result covers create/status/timeline APIs, not chain or ledger capacity.
- The Agent remains evidence-only and cannot sign, broadcast, transfer, or execute generic HTTP,
  SQL, shell, or filesystem operations.
