# SentinelPay contracts (test-only)

`MockUSDC`, `MockDAI`, and `PaymentRouter` exist solely for local Anvil and public testnet
demonstrations. The two mock assets exercise different ERC20 decimals in the deposit pipeline;
`PaymentRouter` provides a non-custodial payment fixture. None of these contracts accepts real
money or provides production custody, upgrades, swaps, fees, withdrawals, or cross-chain actions.

## Verify

```powershell
$env:Path = "C:\\Users\\l\\.foundry\\bin;$env:Path"
forge test
```

## Deploy to local Anvil

1. Start Anvil with `anvil --port 8545`.
2. Copy `.env.example` to `.env` and replace every placeholder with the corresponding **local Anvil** value printed by Anvil.
3. Load the values into the current PowerShell session, then run:

```powershell
forge script script/DeployLocal.s.sol:DeployLocal --rpc-url $env:ANVIL_RPC_URL --broadcast
```

The address-only output is `deployments/local.json`, which is intentionally ignored by Git. Never use a mainnet RPC URL or a real wallet private key with this project.
