# Runtime configuration

## Authentication and approval profiles

| Spring profile | Authentication behavior |
| --- | --- |
| none/default | No authentication adapter; business controllers reject requests without a request-bound principal. |
| `local` | Deterministic local demo bearer fingerprints and identities. |
| `oauth2-jwt` | Spring Security OAuth2 Resource Server with issuer, signature, expiry, and audience validation. |

`local` and `oauth2-jwt` are mutually exclusive. The JWT profile requires
`SENTINELPAY_JWT_ISSUER_URI`; `SENTINELPAY_JWT_AUDIENCE` defaults to `sentinelpay-api`. Validated
tokens must carry `sub`, `actor_type`, non-empty array `roles`, and non-empty array
`merchant_scopes`. Only `ADMIN` may use the `*` merchant scope. This repository does not bundle an
identity provider, token issuer, login UI, or IAM administration plane.

General approval requests default to a 15-minute TTL. The following optional settings control the
domain TTL and bounded recovery sweep:

| Key | Default | Purpose |
| --- | --- | --- |
| `SENTINELPAY_APPROVAL_TTL` | `15m` | Positive duration assigned when a general approval is created. |
| `SENTINELPAY_APPROVAL_EXPIRY_BATCH_SIZE` | `100` | Maximum due records transitioned per scheduled pass. |
| `SENTINELPAY_APPROVAL_EXPIRY_SCAN_DELAY_MS` | `60000` | Fixed delay between passes. |
| `SENTINELPAY_APPROVAL_EXPIRY_SCAN_INITIAL_DELAY_MS` | `60000` | Delay before the first pass after startup. |

Reads, decisions, and replacement creation also expire due records, so correctness does not depend
on a scan firing at the exact expiry instant.

## Real AI provider profile

The `real-provider` profile is explicit, networked, and billable. Default builds continue to use the
keyless deterministic model and embedding implementations. The real profile reads these settings:

| Key | Default | Purpose |
| --- | --- | --- |
| `SENTINELPAY_AI_API_KEY` | none | Required provider credential; never commit or log it. |
| `SENTINELPAY_AI_BASE_URL` | `https://api.openai.com` | OpenAI-compatible base URL without the trailing `/v1` used by Spring AI paths. |
| `SENTINELPAY_AI_MODEL` | `gpt-4.1-mini` | Chat model identifier. |
| `SENTINELPAY_AI_EMBEDDING_MODEL` | `text-embedding-3-small` | Embedding model; it must support 256 dimensions. |
| `SENTINELPAY_AI_PROVIDER` | `openai-compatible` | Bounded provider label written to audit metadata. |
| `SENTINELPAY_AI_TIMEOUT` | `20s` | Positive timeout for each chat request. |

Alibaba Cloud Model Studio was live-smoke-tested with base URL
`https://dashscope.aliyuncs.com/compatible-mode`, chat model `qwen3.7-flash`, and embedding model
`text-embedding-v4`. Qwen 3.7 should use non-thinking mode for this strict structured-output smoke
path. Supply the following Maven system property when running `RealProviderSmokeTest`:

```text
-Dspring.ai.openai.chat.options.extra-body[enable_thinking]=false
```

The smoke test now rejects degraded fallback answers: it requires a schema-valid evidence answer,
allowed runbook citations, an `ANSWERED` audit outcome, and a native allow-listed tool call.

## Chain profiles

SentinelPay supports only an explicit local Anvil profile and an explicit public testnet profile.
Mainnet is not a supported profile. Configuration never includes a private key in YAML, JSON, API
responses, or logs.

## Profiles

| Spring profile | Network | Signer while outgoing is disabled | Signer after explicit enablement |
| --- | --- | --- | --- |
| none/default | none | `DisabledSigner` | startup fails |
| `local` | Anvil | `DisabledSigner` | `LocalDevSigner` |
| `testnet` | Base Sepolia | `DisabledSigner` | `TestnetSigner` |

Only one of `local` and `testnet` may be active. A local or testnet profile requires a valid RPC
URL, positive chain ID and finality count, plus valid Router and MockUSDC addresses. The default
profile rejects `SENTINEL_OUTGOING_TRANSACTIONS_ENABLED=true` during startup.

## Environment keys

| Key | Required when | Notes |
| --- | --- | --- |
| `SENTINEL_CHAIN_RPC_URL` | `local` or `testnet` | HTTP(S) URL only; keep provider secrets out of source control. |
| `SENTINEL_CHAIN_ID` | `local` or `testnet` | `31337` for the documented Anvil setup; `84532` for Base Sepolia. |
| `SENTINEL_CHAIN_FINALITY_CONFIRMATIONS` | `local` or `testnet` | Positive integer. |
| `SENTINEL_CHAIN_PAYMENT_ROUTER_ADDRESS` | `local` or `testnet` | Valid deployed EVM address. |
| `SENTINEL_CHAIN_MOCK_USDC_ADDRESS` | `local` or `testnet` | Valid deployed EVM address. |
| `SENTINEL_SIGNER_PRIVATE_KEY` | only when outgoing is explicitly enabled | Read directly from the process environment; never put it in YAML. |
| `SENTINEL_OUTGOING_TRANSACTIONS_ENABLED` | optional | Defaults to `false`; only `true` enables a test signer. |
| `SENTINEL_TESTNET_FAUCET_URL` | optional testnet documentation | Public faucet URL only; it is not invoked by the application. |
| `SENTINELPAY_WITHDRAWALS_TRACKING_ENABLED` | optional local/testnet worker | Defaults to `false`; enables receipt/finality tracking only for an explicit chain profile. |
| `SENTINELPAY_WITHDRAWALS_RECEIPT_TIMEOUT` | withdrawal tracking | Evidence wait window before unresolved ambiguity opens reconciliation; it is not an auto-release timeout. |
| `SENTINELPAY_WITHDRAWALS_MAXIMUM_AMOUNT_ATOMIC` | withdrawal creation | Positive deterministic per-request cap; asset allow-list and mainnet prohibition still apply. |

Use the repository [.env.example](../.env.example) as a key-only template. `application-local.yml.example`
and `application-testnet.yml.example` document profile values but contain no usable contract address
or secret.

## Local flow

1. Start only the local Anvil environment.
2. Follow the [local deployment instructions](../contracts/README.md#deploy-to-local-anvil).
   Read the generated addresses from `contracts/deployments/local.json`. Git ignores this file.
3. Export the non-secret chain settings. Keep outgoing transactions disabled for API-only work.
4. If a later controlled submission flow is being tested, explicitly set the flag to `true` and
   provide an Anvil-only private key through the current process environment.

The default profile performs no RPC call and cannot broadcast. Explicit local/testnet profiles can
run controlled payment and withdrawal submission only when the outgoing switch and environment-only
signer are both present. Withdrawal tracking is a separate explicit worker switch; enabling it does
not bypass the asset registry, role checks, frozen-funds requirement, or mainnet prohibition.

## Read-only MCP profile

The MCP adapter is absent by default and from the `testnet` profile. It is created only when both
the `local` Spring profile is active and `sentinelpay.mcp.enabled=true`; the generated local demo
profile sets that flag and binds `server.address` to `127.0.0.1`. The endpoint is `/mcp` over Streamable
HTTP and accepts only loopback `Host` and `Origin` values. It uses the same local bearer identities
as REST and has no separate credential configuration.

These settings are a local development contract, not production deployment guidance. Do not expose
the endpoint through a public bind, reverse proxy, or tunnel. See
[the read-only MCP guide](./mcp-readonly-adapter.md) for its fixed protocol and tool bounds.
