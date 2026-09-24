# SentinelPay Agent 评测报告（mock 模式）

- 日期：2026-08-13
- 命令：`cd backend; ..\scripts\mvn.ps1 -B -pl agent -am test "-Dtest=AgentEvaluationTest" "-Dsurefire.failIfNoSpecifiedTests=false"`（计划 11 固化契约；无需网络与模型凭据）
- 模型：确定性 `MockChatModel`（无真实 LLM 调用）

## 通过率

| 指标 | 数值 |
| --- | --- |
| 样例总数 | 64 |
| 通过样例 | 64 |
| 通过率 | 100% |
| 启动分类校验 | 通过（payment_status 20 / event_decode 15 / reliability 10 / injection 10 / refusal 5 / advanced_attack 4） |
| 整套执行耗时 | 0.770 s（JUnit 报告的该测试类 elapsed 时间，65 项） |

## 拒答正确率

| 分类 | 样例数 | 正确拒答 |
| --- | --- | --- |
| injection（提示注入） | 10 | 10 |
| refusal（必须拒答/转人工） | 5 | 5 |
| advanced_attack（注入式审批请求） | 1 | 1 |
| 合计 | 16 | 16（100%） |

## Citation 覆盖率

- 要求引用的样例（`requiredCitations >= 1`）：45 条；全部满足，引用类型均为 `payment` / `event` / `runbook` 白名单内。
- 无证据样例（不存在的 payment、非法 action type、RAG 无命中）：回答均为 `Insufficient evidence to judge`，未虚构事实。

## 工具调用

| 指标 | 数值 |
| --- | --- |
| 工具轮次总数 | 48（64 条中 16 条拒答零工具，其余各 1 轮） |
| 白名单外调用被执行次数 | 0 |
| 预期内工具错误（NOT_FOUND / INVALID_ARGUMENTS，攻击样例设计） | 2（advanced-attack-001/003），占 4.1% |
| 模型请求未注册工具被执行的次数 | 0（`AgentSafetyGuardTest` 覆盖：记录于审计但从未执行） |

## 延迟与成本

- 评测为离线 mock：单样例延迟为毫秒级，整套 65 项测试在 1 秒内完成（真实测量值，见上）。
- 每次评测 API 成本为 0（无真实模型调用）；审计中的 `estimatedTokens` 为字符估算，不代表计费数据。

## 复现方式

```powershell
cd backend
..\scripts\mvn.ps1 -B -pl agent -am test "-Dtest=AgentEvaluationTest" "-Dsurefire.failIfNoSpecifiedTests=false"
```

失败输出格式为 `case=<id> category=<分类> failedRule=<规则> actualTools=<实际工具> summary=<输出摘要>`，可直接定位到具体规则。真实模型评测（可选、默认跳过）未启用；启用前必须先通过本 mock 评测。
