# Third-party notices

SentinelPay first-party source is licensed under the Apache License 2.0, except where a file carries
an explicit SPDX license identifier. Third-party components remain under their respective upstream
licenses; the SentinelPay license does not replace or override those terms.

This file records the direct vendored, redistributed, or operationally significant third-party
boundaries in the source repository. Maven and npm transitive dependencies are resolved from their
package managers and are not copied into the repository. A binary distribution should generate and
review its own dependency SBOM and license report for the exact resolved artifacts.

## Vendored Solidity dependencies

The complete contents of `contracts/lib/` are tracked directly in Git. They are third-party source,
not SentinelPay first-party source.

| Component | Version | License | Preserved license files |
| --- | --- | --- | --- |
| forge-std | 1.16.1 | Apache-2.0 OR MIT | `contracts/lib/forge-std/LICENSE-APACHE`, `contracts/lib/forge-std/LICENSE-MIT` |
| OpenZeppelin Contracts | 5.6.1 | MIT | `contracts/lib/openzeppelin-contracts/LICENSE` |
| OpenZeppelin nested forge-std | 1.9.6 | Apache-2.0 OR MIT | `contracts/lib/openzeppelin-contracts/lib/forge-std/LICENSE-APACHE`, `contracts/lib/openzeppelin-contracts/lib/forge-std/LICENSE-MIT` |
| Compound-derived vendored interface material | upstream version not separately recorded | BSD-3-Clause and file-specific SPDX terms | `contracts/lib/openzeppelin-contracts/contracts/vendor/compound/LICENSE` |
| erc4626-tests | upstream commit not recorded | AGPL-3.0 | `contracts/lib/openzeppelin-contracts/lib/erc4626-tests/LICENSE` |
| halmos-cheatcodes | upstream commit not recorded | AGPL-3.0 | `contracts/lib/openzeppelin-contracts/lib/halmos-cheatcodes/LICENSE` |

The AGPL-3.0 directories are nested OpenZeppelin development and test dependencies. SentinelPay
contracts do not import them, and SentinelPay runtime contracts do not depend on them. Their inclusion
as separately licensed vendored source does not relicense SentinelPay first-party source, but their
license files and notices must remain with redistributed copies.

## Apache Maven Wrapper

`mvnw`, `mvnw.cmd`, and `.mvn/wrapper/maven-wrapper.properties` are Apache Maven Wrapper 3.3.4
tooling licensed under Apache-2.0. The applicable upstream attribution is preserved in the root
`NOTICE`; the Apache-2.0 text is available in the root `LICENSE`. These files must not be represented
as SentinelPay-authored source.

Upstream: <https://github.com/apache/maven-wrapper/tree/maven-wrapper-3.3.4>

## npm dependencies and Remotion

`frontend/package-lock.json` and `demo-video/package-lock.json` pin external npm dependencies;
`node_modules/` is ignored and not redistributed in this repository.

The `demo-video/` source is SentinelPay first-party source. It uses Remotion 4.0.507 as an external
rendering tool. Remotion uses a custom license that permits free use only for eligible entities and
requires a company license in other cases. `@remotion/transitions` is published with `UNLICENSED`
package metadata and no package-local license file; it must not be treated as Apache-2.0 source or as
an unrestricted dependency. This repository does not redistribute that package. Anyone installing
or using the demo-video dependencies must independently confirm authorization under the current
Remotion terms, including the terms applicable to `@remotion/transitions`.

Remotion license: <https://www.remotion.dev/license>

## Container images and command-line tools

The repository references the following images by tag. It does not vendor or redistribute their
image layers or source code.

| Image | Relationship | Upstream license boundary |
| --- | --- | --- |
| `pgvector/pgvector:0.8.1-pg17` | Docker Compose reference | PostgreSQL-style license plus base-image components |
| `redpandadata/redpanda:v24.3.17` | Docker Compose reference | Business Source License 1.1 with an Additional Use Grant and change license/date |
| `ghcr.io/foundry-rs/foundry:v1.7.1` | Docker Compose reference | Apache-2.0 OR MIT |
| `prom/prometheus:v3.3.0` | Docker Compose reference | Apache-2.0 |
| `grafana/tempo:2.10.7` | Docker Compose reference | AGPL-3.0-only, subject to upstream exceptions |
| `grafana/grafana:11.6.0` | Docker Compose reference | AGPL-3.0-only by default, subject to upstream exceptions |
| `grafana/k6:2.1.0` | CI and load-test command reference | AGPL-3.0 |

Using, modifying, or redistributing those images remains subject to their upstream terms. In
particular, the Redpanda Additional Use Grant restricts offering the software as a streaming or
queueing service. Merely referencing an image does not include that image's source in SentinelPay.

`demo-video/public/observability.png` is a locally captured SentinelPay dashboard screenshot that
contains the Grafana product interface and branding. It is included as operational evidence, does
not include Grafana source code, and does not imply Grafana Labs endorsement of SentinelPay.

## GitHub Actions

The workflow remotely references `actions/checkout@v7`, `actions/setup-java@v6`,
`actions/setup-node@v7`, and `foundry-rs/foundry-toolchain@v1`. Their source is not vendored into
SentinelPay. The `actions/*` tools are MIT licensed; `foundry-toolchain` is available under
Apache-2.0 OR MIT. Normal remote workflow references do not change the SentinelPay root license.

## Other package-managed dependencies

Backend Maven dependencies and the remaining frontend/demo npm dependencies retain their own
licenses. They are referenced by POM, package manifest, and lock file rather than vendored in this
repository. If future release artifacts bundle their binaries, the release process must preserve
all applicable license texts, copyright notices, attribution notices, and source-offer obligations.
