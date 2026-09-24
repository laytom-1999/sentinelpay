# SentinelPay 运行手册

## 可观测性入口与 trace 定位

1. Prometheus 位于 `http://localhost:9090`，Grafana 位于 `http://localhost:3000`，Tempo 查询 API 位于 `http://localhost:3200`；OTLP HTTP 接收端为 `http://localhost:4318/v1/traces`。
2. API 响应的 `X-Trace-Id` 是当前 OpenTelemetry trace ID。支付详情页会显示该值；在 Grafana Explore 中选择 Tempo datasource 后可直接按 trace ID 查询。
3. 故障排查先从“SentinelPay Payment Troubleshooting”看板确认支付状态、RPC 失败、索引滞后、Outbox backlog 和开放工单，再用 trace ID 下钻到 HTTP、支付编排与 RPC span。
4. 指标和 trace 只用于定位，不能作为支付成功事实。支付状态、持久化交易/receipt 和 canonical 链事件仍是事实来源。

## 可重复 RPC 故障演练

从仓库根目录执行：

```powershell
powershell -File infra/verify-observability.ps1
```

脚本会构建可执行应用，在隔离端口 `18080` 启动 `local` profile，并把 RPC 指向不可达的 `127.0.0.1:1`。它只在进程内生成临时 signer，且不可达 RPC 保证不会广播交易。脚本自动创建支付、触发一次提交失败，并断言：

- 支付进入 `SUBMISSION_FAILED`，不会自动重试或替换交易；
- `sentinelpay_rpc_failures_total{method="pendingNonce"}` 增加；
- Prometheus 抓取临时演练目标成功；
- 响应返回 32 位 trace ID，且 Tempo 能按该 ID 返回 trace；
- Grafana、Prometheus 和 Tempo 健康。

成功时脚本输出 payment ID 和 trace ID；无论成功失败，都会停止它启动的应用并删除临时 Prometheus 目标。若 `18080` 已占用，可传入其他端口，例如 `-AppPort 18081`。

## RPC 不可用或限流

1. 先确认故障面：提交、receipt 查询和区块查询是否全部失败；`sentinelpay.rpc.failures` 按方法标签区分来源。
2. 不要切换到其他网络的 RPC，也不要启用未配置的签名密钥；保持当前 profile 的链边界。
3. 在签名前明确失败会使支付停在 `SUBMISSION_FAILED`；广播后传输中断则必须停在
   `BROADCAST_UNKNOWN`，不能把“可能已接收”误判成失败。
4. 对 `BROADCAST_UNKNOWN` 先通过 `/api/v1/transactions/operations?paymentId=...` 核对 local
   hash、nonce、provider 与 attempt 状态。再次调用 submit 只会恢复既有 operation：先查 local
   hash，必要时广播完全相同的 signed bytes；不会重新签名、换 nonce 或自动提价。
5. 恢复后不需要手工补数据：receipt 跟踪与索引器都从已保存的证据继续，重复查询不会改变业务状态。

## Receipt 延迟与确认数滞后

1. 区分两种滞后：receipt 未出现（交易未被打包/被丢弃）与 receipt 已出现但确认数未到阈值。后者不算故障，`CONFIRMED` 支付在达到 `finality-confirmations` 前不应被视为完成。
2. receipt 超过配置的 `receipt-timeout` 仍未出现时，支付会迁入 `EXPIRED` 并等待对账工单；不得手工把支付改回 `SUBMITTED` 反复重试。
3. 确认数长时间不增长时，先核对 RPC 的 latest block 是否推进；推进正常则等待，不要调低确认阈值来“放行”支付。
4. 仪表盘上对照 `sentinelpay.payments.by.status` 的 `SUBMITTED`/`CONFIRMED` 存量与 `sentinelpay.payment.finalization.latency`，存量持续增长才视为异常。
5. `safe`/`finalized` RPC tag 仅作为可选证据写入 finality reference；是否进入 `FINALIZED`
   仍由配置的 confirmation count 决定。节点不支持 tag 时不得降低确认数或阻塞正常收敛。

## Nonce、attempt 与 replacement 排查

1. 以 operation 为业务单位，以 attempt 为签名/广播单位。ERC20 approval 和 Router payment
   必须是两个 operation；同一 operation 的 replacement attempts 通过 `replacesAttemptId` 串联。
2. `(chain_id, signer_address, nonce)` 是唯一资源。不要直接修改 `signer_nonce_state` 或删除
   `nonce_reservation` 来“释放” nonce；这会破坏跨实例审计和重启恢复。
3. 指标 `sentinelpay.transaction.attempt.transitions`、`sentinelpay.transaction.nonce.reservations`、
   `sentinelpay.transaction.broadcast.unknown`、`sentinelpay.transaction.replacements` 用于定位，
   PostgreSQL operation/attempt 记录才是事实证据。
4. V1 没有自动或公开 replacement 入口。任何 replacement 必须由受控后端/人工流程显式调用，
   使用原 nonce、至少 12.5% fee bump 且不超过绝对上限；原 attempt 不得覆盖或删除。

## 链索引滞后

1. 查看 `sentinelpay_indexer_lag_blocks`；它等于安全头 `latestBlock - confirmationBuffer` 与 `block_cursor.next_block` 之间待处理块数。数值持续增长才视为滞后，最新确认缓冲区内区块不算滞后。
2. 检查 RPC 的超时、限流和返回的 chain ID。不要切换到主网，也不要使用私钥或发送交易来“修复”索引。
3. 恢复只读 RPC 后，从已保存的 cursor 继续。事件按 `(chain_id, tx_hash, log_index)` 去重，重复投递不会重复投影。
4. 若 cursor 或 canonical header 数据缺失，保留现有 `chain_event`、`chain_block` 和审计记录，创建事故记录后再实施经审查的有限范围重扫；不要直接删除事件或修改支付状态。

## Reorg 或 parent-hash 不连续

1. 停止当前批次，不继续处理该批次后续日志。
2. 保留共同祖先、孤儿 block hash 及受影响事件的证据；将受影响事件标记为非 canonical，不能静默覆盖。
3. 将 cursor 回退到共同祖先后的第一个 block，并用原配置的 Router 与 allow-listed ERC20
   地址/topic 进行有限范围重扫；不得临时扩大 token 或地址范围。
4. 对处于 `CONFIRMED` 或 `FINALIZED` 的关联支付，交由后续受控投影/对账流程处理；值班人员不得在数据库中直接把状态改回成功或失败。
5. 如果无法在祖先查找上限内找到共同祖先，保持索引暂停并升级处理，不扩展扫描范围或改用未配置的合约地址。

## ERC20 入金与账本排查

1. 先通过 `/api/v1/deposits/{depositId}` 核对 chain ID、token、tx hash、log index、block hash
   和状态；未注册 token、零金额或未注册 recipient 不会创建 deposit。
2. `DETECTED`/`CONFIRMING` 不增加 available。核对 latest block 与配置的
   `finality-confirmations`，不要调低阈值或直接写余额来提前放行。
3. `CREDITED` 必须同时存在一个 `DEPOSIT_CREDIT` journal，且 debit/credit 总额相同。
   `/api/v1/balances` 是 entry 聚合结果；禁止直接修改或新增“余额修正”数字。
4. 重复日志、worker 重启或消息重投不应产生第二个 credit journal。核对
   `(chain_id, tx_hash, log_index)`、deposit business key 和 journal business key 后，保留重复
   证据，不要删除已有 journal。
5. 已入账 deposit 在 reorg 后应为 `REVERSED`，并有引用原 journal 的
   `DEPOSIT_REVERSAL`；原 journal 仍可查询且 available 回到入账前值。若原 journal 缺失，
   deposit 进入 `RECONCILIATION_REQUIRED`，不得手工伪造 reversal。
6. registry 来自 local/testnet 配置，不提供在线写 API。metadata 或地址归属冲突应阻止启动；
   不要通过数据库临时放开未知 token、地址派生、sweep 或主网资产。

## ERC20 提现、冻结与结算排查

1. 先通过 `/api/v1/withdrawals/{withdrawalId}` 核对状态和 `freezeJournalId`。除初始
   `REQUESTED` 外的提现必须引用 freeze journal；余额由 journal entries 聚合，禁止直接修改
   available/frozen 数字。
2. `FUNDS_FROZEN` 表示资金已从 available 原子转入 frozen，但尚未授权广播。只有
   `OPS_OPERATOR` 可调用 submit/replace；默认 profile 或未显式启用出站交易时，提交应返回
   `CHAIN_SUBMISSION_DISABLED` 且保持冻结状态不变。
3. `SUBMISSION_PENDING`、`BROADCAST_UNKNOWN` 或 `CONFIRMING` 时，通过
   `/api/v1/withdrawals/{id}/operations` 核对 operation、nonce、local tx hash、attempt sequence、
   provider 和 replacement link。不得删除 nonce reservation、覆盖 attempt 或另建交易绕过
   runtime。
4. `BROADCAST_UNKNOWN` 必须保持 frozen。先按 local hash 查询 receipt/known 状态，恢复过程只
   能使用持久化的相同 signed bytes；超过证据等待窗口仍无法判断时进入
   `RECONCILIATION_REQUIRED`，不得按“失败”释放后再次扣款。
5. 明确节点拒绝、reverted receipt 或已证实 dropped 才能追加 `WITHDRAWAL_RELEASE`，使 frozen
   回 available。单纯 RPC 不可用或客户端超时不是 release 证据。
6. `SETTLED` 必须同时存在成功 receipt、达到确认阈值的 evidence 和
   `WITHDRAWAL_SETTLEMENT` journal（frozen → clearing）。如果 receipt 所在 block 被 reorg，
   系统追加 `WITHDRAWAL_REORG_RESTORE`（clearing → frozen）、标记 attempt 为 `REORGED` 并开
   withdrawal reconciliation case；历史 settlement 不删除。
7. replacement 只能由运营显式触发，使用同一 nonce 和有上限的 fee bump。它不是超时 worker
   的自动动作；原 attempt 仍保留。若 fee cap 不允许 replacement，保持原状态并人工判断。
8. 核对 `sentinelpay.funds.balance.atomic`、`sentinelpay.withdrawals.by.status`、
   `sentinelpay.transaction.broadcast.unknown`、`sentinelpay.transaction.replacements`、
   `sentinelpay.withdrawal.settlement.latency` 和开放对账量；标签不包含 merchant、地址或 tx hash。

## 重复或乱序日志

1. 仅接受已配置 PaymentRouter 地址和期望的 `PaymentExecuted(address,address,address,uint256,bytes32)` topic。
2. 相同 `(chain_id, tx_hash, log_index)` 的日志应只留下一个 `chain_event`；记录重复计数，但不产生额外支付状态迁移。
3. 日志可以乱序到达。先验证所属 block header 已在当前连续扫描范围内，再写入事件；范围外日志必须作为可见异常处理，不应猜测归属区块。

## Outbox 积压或发布失败

1. 先比较 `outbox_event` 中 `published_at IS NULL` 的行数与增长速度；短暂积压不等于故障，持续增长才视为积压。
2. Publisher 采用“带 lease 领取未发布记录 → 等待 broker 确认 → 标记 published”的至少一次流程。发布失败会释放本批未处理 claim；进程在 claim 后崩溃时，过期 lease 会在一分钟后重新可领。不要把未发布行手工删除或手工设置 `published_at`。
3. 消息主题与事件 wire name 一一对应（如 `payment.created.v1`）。排查时先按 `aggregate_id` 在 `outbox_event` 中找到记录，再对照主题消息，不能反过来以 Kafka 消息作为支付事实来源。
4. 确认应用以 `postgres` profile 启动，并显式设置 `SENTINELPAY_MESSAGING_ENABLED=true` 与正确的 `SENTINELPAY_KAFKA_BOOTSTRAP_SERVERS`；默认关闭是安全设计，不代表发布故障。
5. 不要通过重发交易或修改支付状态来“追赶”积压；支付真相由状态机与链上证据决定。

## 消费端重复或乱序事件

1. 所有消费者必须按 `event_id` 在 `processed_event` 中幂等：同一事件重复投递只允许产生一次业务副作用。
2. 乱序到达（发生时间早于该聚合已应用的最新事件）一律不应用，并以 `OUT_OF_ORDER` 结果留在 `processed_event` 中供人工审查；不要猜测顺序后强行投影。
3. 处理器失败时不得写入 `processed_event`，让消息在至少一次投递下可重试；连续失败升级为人工处理，而不是放宽幂等检查。

## 人工对账处理

1. receipt 超时、receipt revert、提交失败、reorg 后无替代交易、链上金额/收款方不匹配，都必须创建 `OPEN` 对账工单，而不是把支付直接标记为失败完成。
2. 每个支付同时最多一个未结案工单；重复请求应返回既有工单，不得叠加新工单。
3. 工单只能按 `OPEN → ACKNOWLEDGED/INVESTIGATING → RESOLVED/ESCALATED` 的顺序流转，每一步都记录操作者与原因；非法流转必须被拒绝。
4. `RESOLVED` 才允许把处于 `RECONCILIATION_REQUIRED` 的支付迁入 `MANUALLY_RESOLVED`；任何工单操作都不允许重发交易或移动资产。

## 当前实施边界

- 当前代码已提供 PostgreSQL durable nonce、operation/attempt 恢复、EIP-1559、有界 primary/secondary RPC、索引/去重/cursor/reorg、支付 timeline 与 reorg 投影、ERC20 入金/提现及平衡账本、原子 Outbox、Redpanda 发布/幂等消费 worker、持久化对账工单，并由真实 PostgreSQL、Anvil、Redpanda 集成测试覆盖；运营控制台、Actuator/Prometheus 指标与 Grafana 看板配置已就绪。
- 控制台仅在后端 `local` profile 下使用固定演示身份；默认 profile 无认证适配器，API 一律拒绝。
- 持久化消息和索引 worker 均为显式开关：分别使用 `SENTINELPAY_MESSAGING_ENABLED=true`、`SENTINELPAY_INDEXER_ENABLED=true`，且需要 `postgres` 与有效的 `local`/`testnet` 链配置。OpenTelemetry 默认导出到本地 Tempo，可通过 `SENTINELPAY_OTLP_TRACES_ENDPOINT` 覆盖；运行环境不能把任何 worker 当作自动转账或自动补偿机制。

## Spring AI / pgvector 故障边界

1. 默认 mock/hashing/in-memory Agent 不读取模型凭据，是离线 CI 与应急回退路径；不要为了恢复问答而临时把真实 provider 配置写入仓库。
2. `real-provider` 的 timeout/rate limit 返回稳定的 evidence-insufficient 结果，不能触发工具或资产副作用。先检查 provider host、model 与低基数指标，不记录 API key、完整问题或 bearer token。
3. Tool callback 只向模型发布 schema；实际调用必须重新进入 `AgentToolRegistry` 的只读白名单、角色、租户、参数、timeout 与调用次数检查。禁止开启 Spring AI 内部工具执行来绕过该边界。
4. `postgres` profile 的知识检索只返回 global 与当前 merchant chunks。跨租户命中、缺失 source 或 audit/approval 无法重载都应视为数据隔离故障，停止真实 provider profile 并回到默认离线路径调查。
5. embedding 维度固定为 256。变更模型/维度前必须新增 migration 并完整 rebuild index；不得在原列上混写不同维度向量。
