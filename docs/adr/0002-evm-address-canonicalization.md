# ADR 0002: Persist EVM addresses in lower-case canonical form

- Status: accepted
- Date: 2026-07-30

EVM addresses are accepted only in full `0x` + 40-hex form and are converted to lower case at the boundary. Comparisons and database uniqueness use this canonical value. A checksum-form address may be added as a display-only representation later, but must not become an identity key.
