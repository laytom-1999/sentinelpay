# 我如何用 Java 设计幂等的链上支付追踪

RPC 返回交易哈希，只说明节点接受了请求，并不等于支付完成。交易可能迟迟没有 receipt、
执行回滚、确认数不足，或者因链重组成为孤块。SentinelPay 的核心设计，是把这些不确定性
建模为可验证状态和不可变证据，而不是用一个 `SUCCESS` 字段掩盖它们。

## 幂等从链调用之前开始

创建支付必须携带 `Idempotency-Key`。服务从认证身份推导商户范围，对请求规范化后计算哈希，
并由 PostgreSQL 的唯一约束维护“商户 + 幂等键”。首次请求创建资源；完全相同的重放返回原
资源；相同键对应不同内容时返回稳定冲突。

支付、首条追加式时间线以及 Outbox 事件在同一个数据库事务内提交。因此，即使进程在响应
前后崩溃，也不会留下“支付已接受但事件永远丢失”的中间态。

可执行证据：

- [`IdempotencyPolicyTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/IdempotencyPolicyTest.java)
- [`JdbcPaymentIntentRepositoryPostgresTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/JdbcPaymentIntentRepositoryPostgresTest.java)
- [`OutboxReconciliationPostgresIntegrationTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/OutboxReconciliationPostgresIntegrationTest.java)

## 提交是状态转换，不是最终结果

提交接口只接收支付 ID，不能覆盖收款人、金额、签名者或交易哈希。网关根据已持久化的支付
意图构造交易，只有拿到哈希后才记录 `SUBMITTED`。分类后的失败进入
`SUBMISSION_FAILED`，系统不会自动重试或替换交易。

独立 worker 轮询 receipt、区块与确认数，逐步推进到确认和最终态。receipt 超时会进入对账，
回滚的 receipt 永远不会成为最终成功。每一步都向时间线追加证据。

可执行证据：

- [`PaymentSubmissionServiceTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/PaymentSubmissionServiceTest.java)
- [`ReceiptTrackingWorkerTest`](../../backend/payment/src/test/java/io/sentinelpay/payment/ReceiptTrackingWorkerTest.java)
- [`AnvilPaymentLifecycleIntegrationTest`](../../backend/integration-tests/src/test/java/io/sentinelpay/integration/AnvilPaymentLifecycleIntegrationTest.java)

## 至少一次投递必须配套去重和顺序策略

Outbox 记录被认领并发布到 Redpanda。发布者或消费者重启不能丢消息，重复投递也不能再次产生
业务副作用。消费者保存已处理事件 ID 和聚合最新版本：重复事件成为空操作，旧版本被拒绝，
处理失败则保持可重试。

这把故障策略写进代码和测试，而不是假设消息系统永远理想运行。

## 链重组不删除历史证据

索引器只沿连续的 canonical 区块头前进，并受安全确认高度限制。检测到父哈希断裂后，它寻找
共同祖先、把孤块事件标为非 canonical、回退游标，再为受影响支付追加 reorg 时间线。旧证据
仍然可查。

“从未看到事件”和“曾在后来被孤立的分支上看到事件”对应不同的运营判断，因此不能简单覆盖。

## AI 是证据界面，不是高权限操作者

运营副驾只有少量经过 JSON Schema 校验的只读工具，并继承调用者的角色和商户范围。答案区分
事实与推断、附带引用和 trace ID。转账、读取密钥、提示词注入等请求都会被拒绝。敏感建议最多
创建审批记录；副驾和审批接口都不会执行资产移动。

默认评测包含 65 个确定性离线用例，因此 CI 不需要 API key，也不依赖外部模型的随机性。

## 如何解读性能数字

在一台已记录配置的开发机上，本地 create/status/timeline 混合负载持续一分钟达到 70.14 req/s，
4,204 个 HTTP 请求零失败；创建 P95 为 58.94 ms，两个读取接口 P95 分别为 26.41 ms 和
26.05 ms。完整前置条件、原始 k6 JSON 和限制见[性能报告](../performance-report.md)。这只是可复现
基线，不是最大容量或生产 SLO。

## 取舍

模块化单体让事务边界和排障保持简单，但 API、worker 与 Agent 仍作为一个单元扩缩容。Redis
未被加入项目，也没有为了“技术栈齐全”而强行接入：当前幂等不变量由 PostgreSQL 可靠维护，
没有真实业务契约时，新增 PING 测试或空适配器只会制造虚假的覆盖率。

这个项目刻意比真实支付处理器更窄。它的作品集价值在于：幂等、最终性、重组、事件可靠性、
租户隔离和 AI 安全的每个主要结论，都能追溯到可运行的代码、测试或报告。
