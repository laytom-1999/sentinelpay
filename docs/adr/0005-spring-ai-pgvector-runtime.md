# ADR 0005: Spring AI 1.1 and pgvector runtime boundary

- Status: Accepted
- Date: 2026-08-11

## Context

SentinelPay already had a deterministic `ChatModel`, `EmbeddingModel`, and `VectorStore` port. That
offline path proves workflow and safety behavior, but it does not prove integration with a real Java
AI runtime or durable retrieval. The upgrade must preserve the Java 21 / Spring Boot 3.5 baseline,
must not make API credentials a build requirement, and must not give an LLM direct access to asset
execution.

Spring AI 1.1.8 is the selected stable line. Its release notes align its dependency baseline with
Spring Boot 3.5.15; SentinelPay remains on the compatible Boot 3.5.x patch line (3.5.16). The
[Spring AI 1.1.8 release](https://spring.io/blog/2026/06/12/spring-ai-1-1-8-1-0-9-avaialble-now/)
and the [Spring AI tool-calling contract](https://docs.spring.io/spring-ai/reference/api/tools.html)
are the upstream compatibility and API references.

## Decision

1. Import the Spring AI 1.1.8 BOM after the Spring Boot 3.5.16 BOM. Do not migrate to Spring Boot 4
   for this portfolio milestone.
2. Keep the SentinelPay `ChatModel` port. The `real-provider` profile supplies a
   `SpringAiChatModelAdapter` backed by Spring AI's OpenAI-compatible model; default and CI use the
   deterministic mock.
3. Publish allow-listed tool definitions as native Spring AI `ToolCallback` JSON schemas, but set
   internal tool execution to false. The existing `AgentToolRegistry` remains the only executor and
   continues to enforce tenant/RBAC, strict arguments, timeout, and the controlled-side-effect
   boundary.
4. Parse final output with Spring AI `BeanOutputConverter<CopilotAnswer>` and then revalidate it with
   the existing domain parser. Invalid output, refusal/empty output, timeout, and provider failure
   return a stable insufficient-evidence result and an explicit audit outcome.
5. Use PostgreSQL with the pgvector extension for durable chunks. A thin JDBC adapter implements the
   existing domain `VectorStore` port so merchant/global filtering is explicit in the SQL predicate.
   Spring AI supplies the real embedding abstraction; the offline profile retains the deterministic
   256-dimension hashing model. The migration and Testcontainers image use the same pgvector build.
6. Persist agent audit and approval records in the existing `postgres` profile. Store a SHA-256
   question digest, provider/model/prompt, tool names, retrieval references, provider token counts
   when available, duration, outcome, and trace ID; never store prompts, API keys, bearer tokens, or
   raw credentials in the audit row.

## Consequences

- A clean build and all deterministic evaluations remain keyless and network-free.
- Running with `real-provider` is explicit and billable; credentials, base URL, and model names come
  only from environment variables.
- Running `postgres,real-provider` provides the complete durable path. `real-provider` alone is a
  smaller smoke-test path with in-memory retrieval.
- The pgvector dimension is fixed at 256 in the migration and provider configuration. Changing it
  requires a migration and full index rebuild, not an in-place configuration edit.
- 2026-08-14 amendment: the non-blocking follow-up is implemented as an explicit `oauth2-jwt`
  Spring Security Resource Server profile. Validated JWT claims map to the existing
  `ActorPrincipal`; service-layer authorization and the deterministic `local` adapter are unchanged.

## Rejected alternatives

- Boot 4 migration: unrelated scope and compatibility risk for no additional job evidence.
- Replacing the domain ports with provider classes: would couple safety/evaluation code to one SDK
  and weaken the offline test path.
- Letting Spring AI execute tools internally: would bypass the actor-aware registry and its audit
  boundary.
- Keeping audit, approval, or retrieval only in memory: does not demonstrate restart recovery.
