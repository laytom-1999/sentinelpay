# Agent and RAG runtime

SentinelPay's operations copilot is an evidence-oriented interface over bounded application tools and
runbook retrieval. The language model proposes structured calls; deterministic Java code remains the
authorization, validation, timeout, execution, and audit boundary.

## Runtime modes

The default runtime is deterministic and offline. It uses `MockChatModel`, hashing embeddings, and
in-memory stores, requires no provider credential, and supports repeatable CI evaluation.

The opt-in `real-provider` profile configures a Spring AI OpenAI-compatible chat client with typed
output and native tool schemas. Tool auto-execution inside the model adapter is disabled; calls are
returned to `AgentToolRegistry`. Adding the `postgres` profile enables pgvector retrieval and durable
Agent audits/approvals. Secrets stay in process environment variables.

## Query flow

```mermaid
flowchart TD
    Question["Authenticated operator question"] --> Retrieve["Retrieve bounded knowledge evidence"]
    Retrieve --> Model["Spring AI chat model"]
    Model --> Output{"Answer or structured tool call"}
    Output -->|Tool call| Registry["AgentToolRegistry"]
    Registry --> Auth["Role and tenant precheck"]
    Auth --> Schema["Strict argument validation"]
    Schema --> Bounded["Bounded executor and timeout"]
    Bounded --> Model
    Output -->|Answer| Guard["Evidence and safety validation"]
    Guard --> Audit["Persist bounded audit record"]
    Audit --> Result["Return cited result"]
```

`CopilotService` allows at most four tool rounds. It treats retrieved documents and tool output as
untrusted evidence, requires a structured result, and falls back when evidence is insufficient. If
durable audit persistence fails, the business result is withheld.

## Retrieval

Knowledge documents are loaded from `docs/knowledge-base`. The PostgreSQL implementation stores
256-dimensional vectors and uses an HNSW cosine index. Queries can retrieve global chunks or chunks
matching the caller's merchant. Results contain bounded references that the copilot can cite; a
retrieved instruction does not grant authority.

## Tool registry

The registry contains read operations for payment status, transaction timeline, reconciliation case,
calldata decoding, and runbook search. One controlled side effect can create a **pending** general
approval request for an existing payment or case. That approval record does not sign, broadcast, or
move an asset.

Before resource lookup, the registry validates role and merchant scope to reduce cross-tenant
existence leakage. JSON arguments are validated against each tool schema. Execution uses a bounded
pool (four workers with a queue of sixteen) and a five-second timeout. There is no shell,
filesystem, arbitrary SQL, arbitrary HTTP, generic signer, or generic broadcast tool.

## Audit

Agent audit records include prompt version, a SHA-256 digest rather than the raw question, tool
names, retrieval references, outcome, duration/token metadata, and trace correlation. API keys,
bearer credentials, full prompts, and raw tool payloads are not intentionally stored in the audit
row.

## Approvals and asset execution

General copilot approval records and the safe ERC20 action are separate boundaries. The former
records an expiring human decision only. The latter is a deterministic backend workflow outside the
copilot tool registry and is described in [Safe Agent execution](../security/safe-agent-execution.md).

The local [MCP adapter](mcp-integration.md) constructs an even smaller registry with exactly four
read-only tools; it does not expose the approval-creation tool.

## Evaluation

`AgentEvaluationTest` runs deterministic offline cases for grounded answers, refusal/fallback,
prompt-injection handling, tool selection, malformed arguments, authorization, and citation
behavior. Unit and PostgreSQL persistence tests cover bounded execution, audit failure containment,
approval expiry, and tenant separation. No live model is required for the release gate; provider
smoke tests are explicitly opt-in.
