# SentinelPay Demo Quickstart

> Demo 只处理模拟资产（本地 Anvil 与公开测试网），不可作为金融产品或生产系统使用。

## 前置条件

| 工具 | 版本要求 | 用途 |
| --- | --- | --- |
| JDK | 21（必须） | 后端构建与运行 |
| Maven | 3.9+（或使用仓库 `mvnw`） | 构建 |
| Docker | 任意带 compose 的引擎 | PostgreSQL / Redpanda / Anvil / Prometheus / Tempo / Grafana |
| Foundry | `forge` 可用 | 合约部署与测试 |
| Node.js | 22（可选） | 运营控制台 `frontend/` |

## 启动顺序

```powershell
# 1. 一键引导：启动基础设施、部署本地合约、生成 git-ignore 的本地配置
powershell scripts/bootstrap-demo.ps1

# 2. bootstrap 已从部署输出自动生成 git-ignored 的 application-local.yml。
#    run-app 从 contracts/.env 读取本地 Anvil 签名私钥，不会输出到终端。

# 3. 启动后端（local profile）
powershell scripts/run-app.ps1
# 若 8080 已占用：powershell scripts/run-app.ps1 -Port 8081

# 4.（可选）启动运营控制台
cd frontend; npm ci; npm run dev -- -p 3001
```

## 环境变量与配置

- `infra/.env`：compose 所需的本地账号/密码（由 bootstrap 从 `.env.example` 复制；仅本地有效）。
- `contracts/.env`：Anvil 部署账号（由 bootstrap 生成；git-ignored；仅使用 Foundry 公开的本地默认账户）。
- `application-local.yml`：后端本地配置（git-ignored）；签名私钥只允许通过环境变量提供，不写入文件。
- 默认（无 profile）运行始终禁止链上广播：`outgoing-transactions-enabled: false`。
- 默认 Agent 为无密钥、无网络的 mock/hashing/in-memory 路径。
- `local` profile 在 loopback 的 `/mcp` 启用固定 MCP `2025-11-25` 只读 adapter；它复用下方 bearer 身份，不进入签名或广播链。

### 可选真实 AI runtime

`real-provider` profile 通过 Spring AI 使用 OpenAI-compatible provider；`postgres` profile 使用
pgvector 并持久化 Agent audit/approval。两者都必须显式开启：

```powershell
$env:SENTINELPAY_AI_API_KEY = '<secret>'
$env:SENTINELPAY_AI_BASE_URL = 'https://api.openai.com'
$env:SENTINELPAY_AI_MODEL = 'gpt-4.1-mini'
cd backend
../mvnw.cmd -pl app spring-boot:run "-Dspring-boot.run.profiles=postgres,real-provider"
```

数据库连接使用 `application-postgres.yml.example` 所示的本地配置；禁止提交真实 API key。
省略 `real-provider` 即回到确定性 mock，省略 `postgres` 即使用内存 Agent stores。

## 演示身份（local profile 固定）

| 角色 | Bearer token |
| --- | --- |
| Merchant API | `sentinelpay-local-merchant-token-v1` |
| Ops viewer | `sentinelpay-local-ops-viewer-token-v1` |
| Ops operator | `sentinelpay-local-operator-token-v1` |
| Approver | `sentinelpay-local-approver-token-v1` |
| Admin | `sentinelpay-local-admin-token-v1` |

这些 token 仅被 `local` profile 接受；其他 profile 一律返回 `401 UNAUTHENTICATED`。
标准 Streamable HTTP MCP client 可连接 `http://127.0.0.1:8080/mcp`，并在每个 HTTP 请求携带相同 bearer header；工具和边界见 [MCP guide](../mcp-readonly-adapter.md)。

## 验证

```powershell
cd contracts
forge test                                      # 先生成 Anvil 集成测试需要的 ignored bytecode
cd ..
powershell scripts/verify.ps1                    # forge build + Maven 全量构建与测试
cd backend
../mvnw.cmd -pl agent -am test "-Dtest=AgentEvaluationTest" "-Dsurefire.failIfNoSpecifiedTests=false"   # Agent mock 评测

cd ..
powershell scripts/inject-demo-faults.ps1 -Drill all   # 对运行中的 API 执行演练
powershell scripts/verify-capstone.ps1                  # 资金/交易/Agent 聚焦证据集
```

健康检查与指标：

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
Invoke-RestMethod http://localhost:8080/actuator/prometheus | Select-String 'sentinelpay_'
```

## 停止与清理

```powershell
cd infra
docker compose down            # 停止，保留数据卷
docker compose down -v         # 停止并删除数据卷（完全重置）
```

清理后重新执行 `scripts/bootstrap-demo.ps1` 即可恢复初始 Demo 状态。

## 干净发布包

以下命令只打包指定 Git commit 中的 tracked 文件，并拒绝构建产物、本地配置和高置信度
凭据模式；输出 ZIP、source commit 和 SHA-256：

```powershell
powershell scripts/package-release.ps1
```

完整的 clean-room 结果、主链路与故障证据见
[capstone evidence map](../capstone-evidence.md) 和 [test report](../test-report.md)。
