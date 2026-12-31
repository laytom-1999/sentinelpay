# Local development

This guide starts the SentinelPay local environment: PostgreSQL/pgvector, Redpanda, Anvil,
Prometheus, Tempo, Grafana, test contracts, the Spring Boot API, and the optional Next.js console.
The standard `run-app.ps1` path uses the lightweight in-memory application adapters; the durable
PostgreSQL/messaging/indexer path is a separate opt-in profile. Both paths use simulated assets only.

## Prerequisites

- JDK 21;
- Maven 3.9+ or the included `mvnw` / `mvnw.cmd`;
- Docker Desktop or Docker Engine with Compose;
- Foundry (`forge`, `cast`);
- Node.js 22 and npm for the console;
- PowerShell for the repository bootstrap scripts.

## Bootstrap

From the repository root:

```powershell
powershell -File scripts/bootstrap-demo.ps1
```

The script starts the local infrastructure, deploys `MockUSDC`, `MockDAI`, and `PaymentRouter` to
Anvil, and generates ignored local application configuration from deployment output. The local Anvil
signer material remains in ignored environment/config inputs and is not printed as part of the normal
run command.

## Start the backend

```powershell
powershell -File scripts/run-app.ps1
```

The script activates only the `local` profile. It enables deterministic demo identity and, through
generated local configuration, the configured Anvil chain adapter, receipt/withdrawal tracking, and
the read-only MCP endpoint. Core repositories remain in-memory on this quick path even though the
Compose services are available.

The default application configuration keeps outgoing transactions, messaging, the indexer, MCP, and
safe actions off until an explicit profile/configuration enables them. The opt-in `postgres` profile
uses the settings shown in
`backend/app/src/main/resources/application-postgres.yml.example`; it activates Flyway-backed stores,
Redpanda messaging, and the chain indexer. Copy that example to an ignored local configuration,
replace its local database password, and start the application with `local,postgres` when durable
end-to-end behavior is required. Supply the Anvil signer through `SENTINEL_SIGNER_PRIVATE_KEY`, as
`run-app.ps1` does, rather than copying it into tracked configuration.

Health should be available at:

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

If port 8080 is occupied, `scripts/run-app.ps1 -Port 8081` selects another API port.

## Start the console

In another terminal:

```powershell
cd frontend
npm ci
npm run dev
```

Open `http://localhost:3001`. The API allows this exact browser origin. If the dev server reports
`EADDRINUSE`, free port `3001` and retry. Grafana uses `http://localhost:3000`.

The console API base is controlled by `NEXT_PUBLIC_API_URL` and defaults to `http://localhost:8080`.

The local role picker uses fixed demo bearer credentials documented by the
[demo quickstart](../demo/quickstart.md). It is not an identity provider and must not be copied into a
deployed environment.

## Optional AI provider

The default Agent runtime is offline and deterministic. To use an OpenAI-compatible provider, put
the credential only in the process environment and activate `real-provider`. The following command
starts the provider plus durable stores with chain submission still disabled by default:

```powershell
$env:SENTINELPAY_AI_API_KEY = '<secret>'
$env:SENTINELPAY_AI_BASE_URL = 'https://api.openai.com'
$env:SENTINELPAY_AI_MODEL = 'gpt-4.1-mini'
cd backend
../mvnw.cmd -pl app spring-boot:run `
  "-Dspring-boot.run.profiles=postgres,real-provider"
```

Provider compatibility, billing, availability, and model behavior are external concerns. Release CI
uses the mock model and does not require this credential.

## Optional read-only MCP

The generated local profile enables the local-only adapter. A Streamable HTTP client connects to
`http://127.0.0.1:8080/mcp`, negotiates revision `2025-11-25`, and supplies the same bearer header on
each request. The endpoint exposes only the four tools documented in
[MCP integration](../architecture/mcp-integration.md).

## Safe-action profile

Safe ERC20 actions remain disabled by default. Enabling the workflow also requires explicit
local/testnet chain, signer, token, recipient, amount, gas, fee, TTL, and budget policy. Do not enable
it on chain ID 1 or with real assets. Read [Safe Agent execution](../security/safe-agent-execution.md)
before changing the example configuration.

## Verification and shutdown

Use the commands in the [testing guide](testing.md) before relying on a local change. To stop the
Compose services while retaining their volumes:

```powershell
docker compose down
```

Generated local YAML and contract environment files are intentionally ignored. Never commit them or
paste their credential values into issues, logs, documentation, or model prompts.
