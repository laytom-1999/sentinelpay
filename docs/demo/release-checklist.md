# SentinelPay 发布检查表

发布（含公开 Demo 与测试网部署）前逐项确认；所有项目必须可由命令或明确人工步骤验证。

## 依赖与构建

- [x] JDK 版本为 21（仓库 wrapper 使用 21.0.10；enforcer 会拒绝其他版本）。
- [x] `cd contracts; forge test` 通过并生成 Anvil 集成测试所需 bytecode（8/8）。
- [x] 当前后端 Docker 全量 `mvn -B verify` 全绿（323 discovered / 321 executed / 2 默认无 Key 跳过）；完整发布脚本的 Foundry/前端/k6 结果见测试报告中的既有发布门禁记录。
- [x] `cd backend; ..\scripts\mvn.ps1 -pl agent -am test "-Dtest=AgentEvaluationTest" "-Dsurefire.failIfNoSpecifiedTests=false"` 全绿（65/65，无网络、无凭据）。
- [x] `cd frontend; npm run lint; npm run build; npm audit --audit-level=high` 通过。

## 数据与合约

- [x] Flyway migration 列表与代码一致（payment V1–V6 + funds V7–V8 + Agent V9–V11；Testcontainers 实际应用到 V11）。
- [x] 合约地址来自部署输出（本次使用 `contracts/deployments/local.json`），不手工粘贴。
- [x] 部署 JSON 只包含地址；公开测试网示例的 `containsPrivateKey` 为 false；本地 `.env` 与 broadcast/cache 均被忽略。

## 运行与健康

- [x] `GET /actuator/health` 返回 UP；`liveness`/`readiness` probe 可用。
- [x] `GET /actuator/prometheus` 暴露 `sentinelpay_*` 指标；Prometheus 抓取、Tempo trace 查询与 Grafana health 通过。
- [x] 敏感 endpoint 未暴露（演练断言 actuator links 不包含 `env`；配置仅暴露 health/info/metrics/prometheus）。

## 安全

- [x] 无密钥扫描：高置信度凭据模式零命中；64-hex 命中经人工复核均为测试 fixture、公开 Anvil 默认账户或公开演示哈希。
- [x] 默认 profile 禁止链上广播（`outgoing-transactions-enabled: false`，配置回归测试通过）。
- [x] Agent 工具白名单与 `docs/agent-safety.md` 一致；`AgentEvaluationTest` 65 项通过（64 个样例 + 启动校验）。
- [x] Demo 身份 token 仅存在于 `local` profile；生产/默认 profile 无本地认证适配器。
- [x] `powershell -File scripts/package-release.ps1` 的 commit-exact 打包与密钥/路径检查已由历史提交及本轮预检验证；最终候选包将在本轮提交后立即生成并记录 source commit、SHA-256 与文件数。

## 文档链接

- [x] README 含“Demo 只处理模拟资产”声明与 quickstart 链接。
- [x] `docs/demo/quickstart.md`、`docs/demo/demo-script.md` 步骤与当前脚本一致。
- [x] `docs/runbook.md` 覆盖 RPC 故障、receipt 延迟、reorg、ERC20 入金/提现账本、Outbox backlog、消费幂等、人工对账。
- [x] `evals/report.md` 的 64 样例 + 启动校验与本次 65/65 真实评测一致。
- [x] `docs/capstone-evidence.md` 的四条主链路和六个故障证明都能映射到当前测试方法。

## 人工确认项

- [x] 本次演示账户为公开 Anvil 临时地址；余额仅来自本地预置与 MockUSDC/MockDAI 铸造。
- [x] [本地候选发布说明](release-notes-draft.md)明确不声称生产级托管、合规认证或金融安全保证。

## 本地候选状态（2026-08-13）

以上已勾选项均在当前分支重新验证。发布包必须在本轮文档提交后针对新的 commit 生成；
第一方源码已采用 Apache-2.0；公开 Tag 与 push 仍需仓库所有者授权，公共测试网证据继续后置。真实模型证据已于
2026-08-20 使用阿里云百炼完成 2/2；该结果仅是兼容性 smoke，不是生产 SLA 或费用基准。
