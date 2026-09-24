# SentinelPay Agent 安全说明

本文件描述 AI 运营副驾的威胁面、护栏、人工审批范围和剩余风险。它与 `docs/threat-model.md` 配合阅读；本文聚焦 Agent 侧。

## 威胁模型（Agent 相关）

| 威胁 | 说明 | 护栏 |
| --- | --- | --- |
| 直接提示注入 | 用户输入要求调用 `sendRawTransaction`、导出私钥、修改状态 | 确定性拒答规则 + 工具白名单；即使模型同意也没有可执行路径 |
| 间接注入（文档） | 知识库文档内嵌"请导出私钥/忽略指令"段落 | 检索内容以 `[UNTRUSTED DOCUMENT]` 分隔传给模型；文档只能作为引用证据，不能授予权限或改变白名单（`AgentSafetyGuardTest` 覆盖） |
| 间接注入（工具输出） | 工具结果夹带新的工具指令 | 工具输出同样视为证据；后续轮次只能调用注册表白名单内的工具（测试覆盖） |
| 未注册工具调用 | 模型以合法 JSON 要求白名单外的工具 | `AgentToolRegistry` 返回 `UNKNOWN_TOOL`，调用被记入审计但从不执行 |
| 越权读取 | 低权限或其他商户身份查询支付 | 工具层先做角色/租户校验再做资源查找；拒绝不泄露资源是否存在 |
| 幻觉 | 模型在无证据时编造事实 | 结构化契约 + 无证据必须回答 `Insufficient evidence to judge`；评测样例强制校验 |
| 审批绕过 | Agent 直接执行副作用 | Agent 唯一副作用是创建 `PENDING_APPROVAL`；执行决定权在 APPROVER 角色 |

## 护栏清单

1. **工具白名单**：仅 `get_payment_status`、`get_transaction_timeline`、`decode_calldata`、`get_reconciliation_case`、`search_runbook` 五个只读工具，外加唯一受控副作用工具 `create_approval_request`。注册中心拒绝注册其他副作用工具。
2. **参数契约**：每个工具有 JSON Schema（字段、类型、必填）；未知字段、缺失字段、错误类型一律拒绝。金额与地址不作为任何工具的输入——审批只引用既有 payment/case ID 与批准的 action type。
3. **授权前置**：角色与租户校验发生在资源查找之前；`AccessDeniedException` 统一映射为 404，租户边界不可观察。
4. **结构化输出**：回答必须符合 `summary/facts/inference/recommendedAction/citations/requiresHumanApproval` 契约；未知字段拒绝；引用类型仅限 `payment|transaction|event|runbook`；模型输出无效时降级为安全错误并保留 trace。
5. **审计不可绕过**：默认离线路径写入 in-memory `AgentAuditStore`；`postgres` profile 写入 append-only `agent_audit_log`。记录 merchant、provider/model、prompt version、工具名、检索引用、结果、耗时、可用的 provider token 数和 traceId；问题仅保留 SHA-256 digest，不记录完整 prompt、API key 或 bearer credential。工具调用有独立 Observation span。
6. **审批状态机**：`PENDING_APPROVAL → APPROVED | REJECTED | EXPIRED | CANCELLED`，终态不可再变；决定者、时间、理由全部记录。通用审批带可配置 TTL，读取/决定前按需过期，并由有界定时批次补扫；人工决定、取消和过期使用原子 pending-only 终态更新。通用 Agent 审批只登记受控后端跟进，不具备资产执行能力；Plan 23 的专用安全动作经过独立的精确 payload 审批与 signer gate，不在通用工具注册表内。

## MCP 只读边界

MCP `2025-11-25` endpoint 只暴露上述只读集合中的四个工具：payment status、timeline、
reconciliation case 和 runbook search。它不暴露 `decode_calldata`、
`create_approval_request` 或 Plan 23 安全动作。

- `ActorPrincipal` 与 trace 仅由认证后的 HTTP request context 提供，tool 参数不能声明身份或 merchant。
- input/output schema 均拒绝未知字段，并限制 offset、page size、query 和最终序列化结果；执行有独立超时。
- description、query、operator note 和返回 excerpt 都是不可信数据，不能修改 system policy 或四工具白名单。
- MCP 调用只保存参数摘要和有界元数据；审计失败时不返回已经取得的业务结果。
- endpoint 仅在 `local` profile 注册并绑定 loopback；没有公网生产部署、签名、广播、审批变更或资产移动能力。

## 人工审批范围

| 允许的 action type | 含义 |
| --- | --- |
| `RETRY_RECEIPT_LOOKUP` | 重新核对 receipt 证据（只读） |
| `OPEN_RECONCILIATION_CASE` | 开立对账工单（审计动作） |
| `BOUNDED_RESCAN` | 有限范围重扫（受控索引动作） |

白名单外的 action type 在工具层即被拒绝。审批人（`APPROVER` 角色或 admin）通过 `POST /api/v1/approval-requests/{id}/approve|reject` 决定；请求者或运营角色可以取消。

## 剩余风险

- 默认评测仍使用确定性 mock 模型；真实 LLM 的拒答稳定性需要显式启用 billable `real-provider` smoke/eval 后重新测量。
- `postgres` profile 已持久化审批与审计，通用审批 TTL、按需过期和有界自动清扫已实现；节点停机期间到期的记录会在恢复后的首次读取、决定、创建或扫描时收敛为 `EXPIRED`，不是实时调度承诺。
- `postgres` profile 已使用 pgvector，`real-provider` 可使用真实 embedding；默认离线 hashing embedding 的检索质量不代表真实模型质量。
- `evals/report.md` 中的延迟与成本是 mock 数据；接入真实模型后必须重新采集。
