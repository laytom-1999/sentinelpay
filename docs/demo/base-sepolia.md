# Base Sepolia 可选部署指南

> Base Sepolia 仅用于展示公开交易哈希与合约事件，不作为 CI 或核心 Demo 的前提。公开测试网不可用时，Demo 回退到 Anvil 仍可完整展示。

## 账户与资金

1. 为演示创建**临时** EOA；不要复用任何真实钱包。
2. 通过公开 faucet 获取 Base Sepolia ETH（用于 gas）：
   - Base 官方 faucet：<https://portal.cdp.coinbase.com/products/faucet>
   - 备选：Alchemy / QuickNode 的 Base Sepolia faucet。
   - faucet 领取通常需要登录与限流；领取失败时直接回退 Anvil，不要等待。
3. 私钥只保存在本地环境变量（如 `BASE_SEPOLIA_DEMO_PRIVATE_KEY`），绝不写入仓库、部署文件或文档。

## 部署

```powershell
cd contracts
# .env 中提供 BASE_SEPOLIA_RPC_URL 与 BASE_SEPOLIA_DEMO_PRIVATE_KEY（本地、git-ignored）
forge script script/DeployLocal.s.sol --rpc-url $env:BASE_SEPOLIA_RPC_URL --broadcast
```

- 部署输出写入 `deployments/base-sepolia.example.json` 同构的地址 JSON（仓库内仅存样例模板，真实输出保存在本地或发布说明中）。
- gas 预估：部署前先 `forge estimate` 或以 `--slow` 观察 nonce；faucet 余额不足时中止并回退 Anvil。

## 地址验证

- 用 `cast address <deployer>` 与部署输出比对；
- 用 `cast code <contractAddress> --rpc-url <rpc>` 确认合约已部署（非 `0x`）；
- 用 `cast call <mockUsdc> "balanceOf(address)(uint256)" <payer> --rpc-url <rpc>` 验证铸造。

## 交易浏览器链接格式

- 交易：`https://sepolia.basescan.org/tx/<txHash>`
- 合约：`https://sepolia.basescan.org/address/<contractAddress>`
- 事件：`https://sepolia.basescan.org/tx/<txHash>#eventlog`

发布说明中引用公开链接时只包含交易哈希与地址，不包含任何凭据。

## 故障回退到 Anvil

| 症状 | 回退 |
| --- | --- |
| faucet 无余额/限流 | 使用本地 Anvil Demo；跳过公开哈希展示 |
| RPC 超时或限流 | 换备用公共 RPC；仍失败则回退 Anvil |
| 部署失败（nonce/gas） | 清空本地部署输出，重新从 Anvil 演练开始 |
| 测试网 reorg/拥堵 | Demo 说明中注明测试网状态不可控，以本地复现为准 |

任何情况下不得为了“修好”测试网演示而放宽安全边界（降低确认数、暴露私钥、跳过审批）。
