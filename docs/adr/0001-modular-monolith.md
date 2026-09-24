# ADR-0001: Start with a modular monolith

**Status:** Accepted  
**Date:** 2026-07-30

## Context

SentinelPay will eventually contain payment orchestration, EVM interaction, chain indexing, reconciliation, and an AI operations copilot. These capabilities have different runtime characteristics, but the first goal is a credible, testable portfolio project rather than premature distributed-system complexity.

## Decision

The first implementation is a Maven multi-module, modular monolith:

- `domain` contains framework-independent business concepts and ports.
- `payment`, `chain`, `reconciliation`, and `agent` contain bounded implementation areas.
- `app` owns HTTP, configuration, observability, and dependency composition.
- asynchronous behavior is introduced through explicit domain events and an Outbox in later plans.

Modules may become independently deployable workers only when a measurable operational reason exists, such as different scaling needs for block indexing or long-running reconciliation.

## Consequences

### Positive

- A single local process simplifies debugging, tests, and portfolio demonstrations.
- Module dependencies make domain boundaries visible before network boundaries are introduced.
- Payment state transitions can be tested without Kafka, Docker, or a blockchain node.

### Negative

- A defective module can affect the full application process during the MVP.
- Future extraction requires preserving ports, event contracts, and dependency direction.

## Guardrails

- No module may depend on `app`.
- `domain` must not depend on Spring, JPA, web3j, Kafka, or an LLM framework.
- Controllers must delegate to application services; they cannot mutate persistence state directly.
- New cross-module behavior must be represented as an explicit interface or domain event.
