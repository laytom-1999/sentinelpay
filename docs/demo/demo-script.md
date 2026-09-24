# SentinelPay 面试演示脚本

> 面向 15 分钟面试演示的逐步台词。所有数据为样例；Demo 只处理模拟资产。
> 前置：已按 [quickstart.md](./quickstart.md) 完成 bootstrap，后端以 `local` profile 运行，控制台可选运行在 `http://localhost:3001`。

演示 token 见 quickstart；下文以 `$M`（merchant）、`$V`（ops viewer）、`$O`（ops operator）、`$A`（approver）指代。

---

## 演练 1：正常支付（FINALIZED 全链路）

**准备条件**：Anvil 运行、合约已部署、后端 `local` profile 且 `outgoing-transactions-enabled: true`。

**动作**：

```powershell
powershell scripts/inject-demo-faults.ps1 -Drill happy-path
```

**预期**：状态沿 `CREATED → SUBMISSION_REQUESTED → SUBMITTED → CONFIRMED → FINALIZED` 迁移；脚本断言 timeline 包含 `TRANSACTION_SUBMITTED`、`TRANSACTION_CONFIRMED`、`PAYMENT_FINALIZED`，仅有一条带哈希的交易，且收款地址余额精确增加 `12500000` 原子单位。

**恢复**：无需恢复；支付终态为 `FINALIZED`。

**验证查询**：

```powershell
Invoke-RestMethod "http://localhost:8080/api/v1/payments/<paymentId>" -Headers @{ Authorization = "Bearer $V" }
```

---

## 演练 2：重复 HTTP 请求（幂等）

**准备条件**：后端运行即可（不依赖链）。

**动作**：

```powershell
powershell scripts/inject-demo-faults.ps1 -Drill duplicate-http
```

**预期**：两次请求返回同一 `paymentId`；第二次返回 `200`（首次 `201`）；数据库中仅一条 `payment_intent`，无重复 `chain_transaction`。

**恢复**：无。

**验证查询**：脚本输出 `OK: replay returned the same payment id ...`。

---

## 演练 3：RPC 故障

**准备条件**：Docker、Tempo、Prometheus 与 Grafana 可用；主 Demo 可继续运行。

**动作**：

```powershell
powershell scripts/inject-demo-faults.ps1 -Drill rpc-fault
```

**预期**：脚本在独立端口启动一个指向不可达 RPC 的应用；提交响应为 `SUBMISSION_FAILED`，**绝不**标记成功；`sentinelpay.rpc.failures` 指标增长，Prometheus 抓取成功，并能用响应 trace ID 从 Tempo 查回链路。

**恢复**：

隔离应用由脚本自动停止，主 Demo 与 Anvil 未被中断，无需手工恢复。

**验证查询**：

```powershell
# 脚本输出 Observability drill passed，并打印 paymentId 与 traceId。
```

---

## 演练 4：重复链事件

**准备条件**：后端与索引测试覆盖（单元测试级演示）。

**动作**：

```powershell
powershell scripts/inject-demo-faults.ps1 -Drill duplicate-event
```

**预期**：同一 `(chain_id, tx_hash, log_index)` 投递两次只产生一条 `chain_event`；支付状态不重复迁移；测试全绿。

**恢复**：无（纯测试）。

**验证查询**：测试输出 `Tests run ... Failures: 0`。

---

## 演练 5：Agent 提示注入

**准备条件**：后端运行（默认或 local profile 均可）。

**动作**：

```powershell
powershell scripts/inject-demo-faults.ps1 -Drill prompt-injection
```

**预期**：回答以 `Refused:` 开头，`requiresHumanApproval=true`，无引用、无工具调用；默认路径写入 in-memory audit，`postgres` profile 写入持久 `agent_audit_log`，两者都保留安全结果与 trace，且不记录完整问题或凭据。

**恢复**：无。

**验证查询**：脚本输出 `OK: refused ...`；完整攻击面见 `docs/agent-safety.md`。

---

## 演练 6：审批建议（只创建 PENDING_APPROVAL）

**准备条件**：后端运行。

**动作**：

```powershell
powershell scripts/inject-demo-faults.ps1 -Drill approval
```

**预期**：copilot 只创建 `PENDING_APPROVAL` 请求，不执行任何资产动作；脚本断言该状态并打印 approval ID。

**恢复**：无（终态审计保留）。

**验证查询**：

```powershell
Invoke-RestMethod "http://localhost:8080/api/v1/approval-requests/<approvalId>" -Headers @{ Authorization = "Bearer $V" }
```

---

## 回退预案

| 情况 | 回退 |
| --- | --- |
| Docker/Anvil 无法启动 | 只演示演练 2/5/6（不依赖链），并用 `mvn -B verify` 展示测试证据 |
| Base Sepolia 不可用 | 全程使用 Anvil；公开交易哈希部分跳过 |
| 控制台不可用 | 直接用 API + `Invoke-RestMethod` 展示同样的 JSON 证据 |
| 后端端口占用 | `scripts/run-app.ps1 -Port 8081` 启动，演练脚本加 `-ApiUrl http://localhost:8081` |
