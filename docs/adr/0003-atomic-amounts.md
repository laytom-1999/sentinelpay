# ADR 0003: Represent token quantities as atomic decimal strings

- Status: accepted
- Date: 2026-07-30

Money and nonce values must not use binary floating-point types. SentinelPay persists `amount_atomic` with `token_decimals` and exposes integer strings in JSON. This retains exact ERC-20 precision across Java, SQL, JavaScript clients, chain adapters, and AI tool calls.
