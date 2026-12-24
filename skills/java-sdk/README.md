# Ditto Java Server SDK Skill

## Contents

- [Scope](#scope)
- [Supported versions](#supported-versions)
- [Capability map](#capability-map)
- [Verification](#verification)
- [Installation](#installation)
- [Maintenance](#maintenance)

Agent skill for writing and reviewing Ditto **Java Server SDK** code.

## Scope

Covers `com.ditto:ditto-java` + `com.ditto:ditto-binaries` (v5) on JVM servers — Spring
Boot and plain Java on Linux, macOS (Apple silicon) and Windows: Gradle/Maven setup and
native binaries, connecting, authentication, lifecycle, transports, subscriptions, DQL
execution with `CompletionStage`, observers and `Flow.Publisher`, transactions,
indexing, attachments, presence, observability, errors, testing, encryption at rest and
Data Streams (5.4). Structured against the twenty capability IDs of the agent-skills
SDK skill specification.

Deliberately **out of scope** — these have their own skills:

- Android → `kotlin-sdk` (v5 `ditto-java` has no Android target; the Kotlin skill documents Kotlin)
- DQL syntax and semantics → `write-dql`
- CRDT type selection and document structure → `data-modeling`
- Subscription semantics and mesh propagation → `sync-subscriptions`
- Transport strategy and mesh formation → `ditto-mesh-networking`
- Data Streams design → `data-streams`

## Supported versions

For new services check Maven Central for the latest stable release; **5.4.0 is this
skill's knowledge baseline** (verified on 5.4.0-preview.1; GA not yet released) — not a permanent
dependency recommendation.

| Ditto SDK | Package version | Status |
|---|---|---|
| 5.4.x | 5.4.0-preview.1 | Baseline — executed (preview build; re-verify at GA) |
| 5.3.x | 5.3.1 | Supported — executed |
| 5.2.x | 5.2.0 | Supported — executed |
| 5.1.x | 5.1.1 | Supported — executed |
| 5.0.x | 5.0.4 | Supported — executed |
| 4.14.x | — | No Java Server artifact; v4 Java was Android-only |

## Capability map

**Targets vocabulary for this SDK:** `linux | macos | windows | all`. `all` means every
JVM platform with a `ditto-binaries` build (Linux x64/arm64, macOS arm64, Windows x64).
Local execution ran on macOS arm64; Linux x64 is covered by the `java-skill-tests.yml`
CI workflow.

| ID | Capability | Support | Evidence | Targets |
|----|-----------|---------|----------|---------|
| CAP-01 | Prerequisites, toolchain, package install | yes | executed | all |
| CAP-02 | Platform permissions, entitlements, build config | partial | executed | all |
| CAP-03 | Connecting: config, opening, persistence directory | yes | executed | all |
| CAP-04 | Authentication and identity | yes | executed | all |
| CAP-05 | Lifecycle: start/stop sync, shutdown, ownership | yes | executed | all |
| CAP-06 | Customizing transports | yes | executed | all |
| CAP-07 | Sync subscriptions and sync scopes | yes | executed | all |
| CAP-08 | Querying the store: executing DQL | yes | executed | all |
| CAP-09 | Transactions | yes | executed | all |
| CAP-10 | Indexing | yes | executed | all |
| CAP-11 | Observers, diffing and back-pressure | yes | executed | all |
| CAP-12 | Attachments | yes | executed | all |
| CAP-13 | Presence graph and connection requests | yes | executed | all |
| CAP-14 | Sync status and local commit tracking | yes | executed | all |
| CAP-15 | Logging, diagnostics and stats | yes | executed | all |
| CAP-16 | Error handling | yes | executed | all |
| CAP-17 | Device storage management and eviction | yes | executed | all |
| CAP-18 | Testing | yes | executed | all |
| CAP-19 | v4 to v5 migration, API and on-disk store | partial | docs-sample | all |
| CAP-20 | Preview and platform-specific APIs | preview | executed | all |

Rows that are not `Support: yes`:

- **CAP-02 `partial`** — a server JVM has no OS permission or entitlement model; the
  build configuration that matters (JDK 17, `ditto-binaries` platform selection, Spring
  Boot packaging) is covered and executed. Bluetooth LE, LAN discovery and Wi-Fi Aware on
  desktop hosts need OS-level radio access that was not exercised ([`references/setup.md`](references/setup.md)).
- **CAP-19 `partial`** — there is no 4.14.x Java Server artifact to migrate from; v4 Java
  ran on Android (`live.ditto:ditto`), whose v5 successor is the Kotlin SDK. The API
  mapping is taken from the Java v4 migration guide and checked against the 5.x sources;
  no v4 code was executed ([`references/versions.md`](references/versions.md)).
- **CAP-20 `preview`** — Data Streams, **5.4.0+ only**: public preview that "may change
  without notice"; there is no opt-in annotation, and it uses NGN, which is enabled by
  default on 5.4 (executed with no configuration). Executed with two peers in one JVM
  over TCP loopback ([`references/data-streams.md`](references/data-streams.md)). The
  5.4 reliable UDP multicast transport is off by default; only its defaults were executed,
  not sync between peers ([`references/preview.md`](references/preview.md)).

Evidence notes:

- **CAP-04 `executed`** covers the offline-license identity and activation failures in
  CI, and a real Ditto Server login (`Connect.Server` + expiration handler +
  `login(token, DittoAuthenticationProvider.development())`) run locally with server
  credentials; CI is offline-only and skips that sample. 5.3+ failure codes executed:
  a wrong token is `CREDENTIALS_REJECTED`, an unreachable server `RETRYABLE_OR_UNKNOWN`.
  The `timeUntilExpiration == 0` first-call timing is docs-sourced.
- **CAP-02 `executed`** covers the Gradle capability and Maven classifier builds, the
  missing-binaries failure (`ExceptionInInitializerError` on the first
  `DittoFactory.create`) and a Spring Boot `bootJar` started with `java -jar`.
- **CAP-06 / CAP-07 / CAP-13 / CAP-14 `executed`** — two and three peers in one JVM
  syncing over loopback TCP and WebSocket listeners; presence graph and connection
  requests; `system:data_sync_info` observed. BLE, LAN discovery between hosts, Wi-Fi
  Aware and multicast sync were not run.
- **CAP-19 `docs-sample`** — <https://docs.ditto.live/sdk/latest/migration-guides/java-v4>;
  each v5 name it uses was found in the 5.0.4 and 5.4.0-preview.1 sources.

## Verification

**Executed against** 5.0.4, 5.1.1, 5.2.0, 5.3.1 and 5.4.0-preview.1 locally on macOS arm64
(OpenJDK 17.0.21, Gradle 9.9.3, Spring Boot 4.2.1); Linux x64 (Temurin 17) is covered by
the `java-skill-tests.yml` CI workflow:

- the published Spring Boot program over HTTP, and a context-shutdown test that checks
  the subscription, observer and `Ditto` are closed and the directory reopens;
- behavior probes: observer threads, serialization, coalescing, `signalNext`, diffs,
  `Flow.Publisher`, exception-closes-observer, dropped handles not collected; results
  closed after handlers; stage-vs-throw error surfacing and exact messages; transactions;
  indexes; `EVICT`; attachments; activation and lifecycle errors; directory locking and
  relative-path resolution for both `persistenceDirectory` overloads; checked exceptions
  from `DittoFactory.create`; an offline license with a mismatched database ID;
- a Spring MVC Server-Sent Events endpoint fed by an observer, including closing the
  observer when the client disconnects;
- every Java block in the skill, generated from compiled fixture code and run;
- 5.2+: `systemParameters`; 5.3+: subscription priority, local attachment check;
- 5.4.0-preview.1: Data Streams between two peers (streams, arguments, reliability,
  statuses, candidate ownership, error reasons, compression), encryption at rest (key required,
  wrong key, unexpected key, key length, destroyed key), `deleteStore`, multicast defaults.

Version differences found by execution: `Ditto` is not `AutoCloseable` on any line; the
deprecated `startSync()`/`getSdkVersion()` shims do not exist on 5.0; a duplicate
`INSERT` fails with `StoreException` on 5.0 but `UnknownException` from 5.1; 5.0 rejects
`SET x = x - 100`; before 5.4 float32-representable doubles read back as float32.

**Not verified:** two-peer sync over LAN, BLE, Wi-Fi Aware or reliable UDP multicast
between hosts; Windows and Linux arm64 hosts; `5.4.0` GA (preview only); attachment garbage collection; composite
indexes and `ADVISE` from Java.

**Last verified:** 2026-12-23.

## Installation

```bash
# Claude Code
/plugin marketplace add getditto/agent-skills
/plugin install ditto-java@ditto-plugins
```

For other agent tools, see the agent-skills repository's Java installation guide.

## Maintenance

When the SDK ships a new minor version:

1. Diff the public API of the new `ditto-java` sources jar against the previous line.
2. Update `references/versions.md` first — it is the source of truth for version claims.
3. Run the fixture against the new version and update **Verification**.
4. Re-check the capability map: a `partial`/`preview` row may have changed.
