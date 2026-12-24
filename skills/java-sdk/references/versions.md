# Versions and migration — Ditto Java Server SDK

The **single source of truth** for version claims in this skill: every inline "5.3+"
or "5.4+" tag elsewhere must agree with this file.

> **Sources for this file.** Public method signatures diffed across the
> `com.ditto:ditto-java` / `ditto-java-common` sources jars 5.0.4, 5.1.1, 5.2.0, 5.3.1 and
> 5.4.0-preview.1 (Maven Central); the fixture compiles and runs on each of them.
> <https://docs.ditto.live/sdk/latest/migration-guides/java-v4>,
> <https://docs.ditto.live/sdk/latest/migration-guides/java-dql>,
> <https://docs.ditto.live/sdk/latest/compatibility/java>,
> <https://docs.ditto.live/sdk/latest/release-notes-hub/java>.

## Contents

- [Supported versions](#supported-versions)
- [Package coordinates per version line](#package-coordinates-per-version-line)
- [Capability availability matrix](#capability-availability-matrix)
- [What each 5.x line added](#what-each-5x-line-added)
- [Deprecated API and its replacement](#deprecated-api-and-its-replacement)
- [CAP-19 v4 to v5 migration, API and on-disk store](#cap-19-v4-to-v5-migration-api-and-on-disk-store)
- [Before 5.4.0 GA](#before-540-ga)

## Supported versions

| Ditto SDK | Verified on | Status |
|---|---|---|
| 5.4.0 | 5.4.0-preview.1 | Skill baseline (verified on 5.4.0-preview.1; GA not yet released). Re-verify at GA |
| 5.3.x | 5.3.1 | Supported |
| 5.2.x | 5.2.0 | Supported |
| 5.1.x | 5.1.1 | Supported |
| 5.0.x | 5.0.4 | Supported |
| 4.14.x | — | **No Java Server artifact.** v4 Java ran on Android only |

"Verified" means the whole fixture — the Spring Boot app over HTTP, every behavior probe
and every published sample — passed on that version locally on macOS arm64; Linux x64 is
covered by the `java-skill-tests.yml` CI workflow. For a new service resolve the latest
stable `com.ditto:ditto-java` from Maven Central; an existing project's pin wins.

Platforms (docs): JDK 17+; Linux x64/arm64 (Ubuntu 20.04+), macOS arm64 (12+),
Windows x64 (10+), ChromeOS 116+. **No Android target in v5** — Android apps use the
Kotlin SDK (`com.ditto:ditto-kotlin`). Calling it from Java code was not checked by this
skill.

## Package coordinates per version line

| Line | API | Native libraries |
|---|---|---|
| 5.x | `com.ditto:ditto-java:<v>` | `com.ditto:ditto-binaries:<v>` — same version, always |
| 4.x | `live.ditto:ditto:<v>` (Android AAR) | bundled in the AAR |

`ditto-binaries` without a capability is one jar holding every platform's library
(~80–130 MB depending on version). Gradle capabilities select one platform:
`com.ditto:ditto-binaries-{linux-x64,linux-arm64,macos-arm64,windows-x64}` on every 5.x
line, plus `linux-musl-x64` in 5.4.0-preview.1. Setup detail:
[setup.md](setup.md).

## Capability availability matrix

| Capability | 5.0 | 5.1 | 5.2 | 5.3 | 5.4 |
|---|---|---|---|---|---|
| `DittoFactory.create`, DQL, observers, transactions, attachments, presence | yes | yes | yes | yes | yes |
| `Ditto.VERSION` | yes | yes | yes | yes | yes |
| `DittoConfig.Builder.systemParameters(Map)` | — | — | yes | yes | yes |
| Support bundles (`EXECUTE FUNCTION system_request_support_bundle()`) — docs-sourced, not executed | — | — | yes | yes | yes |
| `DittoTransactionInfo.getHintOrNull()` (via `tx.getInfo()`) | — | — | yes | yes | yes |
| `EncryptionException.getReason()` | — | — | yes | yes | yes |
| Subscription priority (`DittoSyncSubscriptionOptions`, `getPriority()`) | — | — | — | yes | yes |
| `DittoStore.isAttachmentAvailableLocally(token)` | — | — | — | yes | yes |
| `AuthenticationException.getFailureCode()` / `.getClientInfoJSON()` (`LoginResult.clientInfoJSON()` exists on every 5.x line) | — | — | — | yes | yes |
| Data Streams (`ditto.getDataStreams()`) — public preview | — | — | — | — | yes |
| Encryption at rest (`DittoEncryptionKey`, `Builder.encryptionKey`, `isEncrypted()`) | — | — | — | — | yes |
| `DittoFactory.deleteStore(databaseId[, dir])` | — | — | — | — | yes |
| Multicast transport (`DittoMulticastConfig`) | — | — | — | — | yes |

## What each 5.x line added

- **5.0 only** — a `DittoLogger.setCustomLogCallback` installed before the first
  `DittoFactory.create` in the process is dropped; install it (again) after `create`.
  `UPDATE … SET x = x - 100` is rejected ("Forbidden: Document references
  in mutation values"; 5.1+ accepts it); a duplicate `INSERT` fails with `StoreException`
  (5.1+: `UnknownException`).
- **5.0–5.3** — a double that fits exactly in float32 (`0.5`, `31999.5`) is stored as
  CBOR float32 and `asDouble()` rejects it; 5.4 reads it as a double. Use the `readNumber`
  helper in [store.md](store.md#numbers-are-strict) on every line.
- **5.1** — added the deprecated compatibility shims `Ditto.startSync()`, `stopSync()`,
  `isSyncActive()` and `getSdkVersion()`. They **do not exist on 5.0**; on any line
  write `ditto.getSync().start()` and `Ditto.VERSION`. 5.1 also brought JOINs,
  composite indexes and `RETURNING` to DQL (see the `write-dql` skill if installed,
  otherwise <https://docs.ditto.live/dql/dql>).
- **5.2** — `DittoConfig.Builder.systemParameters(Map<String, Object>)` applies DQL
  system parameters when the instance opens (executed:
  `Map.of("DQL_STRICT_MODE", false)` reads back as `dql_strict_mode = false` from
  `SHOW DQL_STRICT_MODE`); support bundles via `EXECUTE FUNCTION system_request_support_bundle()`
  (docs-sourced, not executed); `DittoTransactionInfo.getHintOrNull()` (via `tx.getInfo()`); typed reasons on
  `EncryptionException`.
- **5.3** — subscription priority: `new DittoSyncSubscriptionOptions.Builder()
  .priority(DittoSyncSubscriptionPriority.HIGH)`; levels `HIGH`, `NORMAL` (default),
  `LOW`, `BULK` (executed); `isAttachmentAvailableLocally`; `AuthenticationException`
  failure codes and `getClientInfoJSON()`. Peers without a priority run at `NORMAL`.
- **5.4** — Data Streams (public preview, no opt-in, enabled by default:
  [data-streams.md](data-streams.md)); encryption at rest and `deleteStore`
  ([encryption.md](encryption.md)); the reliable UDP multicast sync transport
  (`peerToPeer().multicast()`, preview, off by default, not executed between peers)
  ([preview.md](preview.md)); a `linux-musl-x64` binaries capability in the preview.
  `DataStreamsException` (5.0+) and `EncryptionException` (5.2+) existed earlier but are
  raised only from 5.4.

## Deprecated API and its replacement

Deprecated on every 5.x line that has it; the fixture compiles with `-Xlint:all -Werror`,
so none of these appear in the skill.

| Deprecated | Use |
|---|---|
| `ditto.startSync()` / `stopSync()` / `isSyncActive()` (5.1+) | `ditto.getSync().start()` / `stop()` / `isActive()` |
| `ditto.getSdkVersion()` (5.1+) | `Ditto.VERSION` |
| `ditto.createDiffer()`, `DittoDiffer` | `registerObserver(query, (DittoQueryResult r, DittoDiff d) -> …)` or `observe` with a diff |
| `getAuth().setCallback(DittoAuthenticationCallback)` | `getAuth().setExpirationHandler(...)` |
| `DittoPresence.getPeerMetadata()` / `DittoPeer.getPeerMetadata()` | `getPeerMetadataObject()` |
| `getIdentityServiceMetadata()` (peer, connection request) | the `…Object()` variants |

## CAP-19 v4 to v5 migration, API and on-disk store

There is **no v4 Java Server SDK**: v4 Java ran on Android through `live.ditto:ditto`.
A v4 Android Java app moving to v5 must move to the Kotlin SDK (v5 `ditto-java` has no
Android target); a JVM service is new v5 code. The mapping below (docs-sourced, from the
Java v4 guide, then checked against the 5.x sources) is what v4-trained code needs
rewritten.

| v4 | v5 |
|---|---|
| `new Ditto(deps, new DittoIdentity.OnlinePlayground(ctx, appId, token, false, url))` | `DittoFactory.create(new DittoConfig.Builder(databaseId).connect(new DittoConfig.Connect.Server(url)).build())`, then `getAuth().setExpirationHandler(...)` that calls `login(token, DittoAuthenticationProvider.development())` |
| `DittoIdentity.OfflinePlayground` | `new DittoConfig.Connect.SmallPeersOnly()` + `setOfflineOnlyLicenseToken` |
| `appId` | `databaseId` |
| `ditto.startSync()` / `stopSync()` | `ditto.getSync().start()` / `stop()` |
| `ditto.updateTransportConfig(...)` to add the cloud URL, `disableSyncWithV3()` | remove — `Connect.Server` handles both |
| `ditto.getStore().collection("cars").find(...).observeLocal(...)` (legacy query builder) | DQL: `getStore().execute` / `registerObserver` ([java-dql guide](https://docs.ditto.live/sdk/latest/migration-guides/java-dql)) |
| `getPeerKeyString()`, `isConnectedToDittoCloud()` | `getPeerKey()`, `isConnectedToDittoServer()` |
| Default directory `ditto` | `ditto-<databaseId>`; set `persistenceDirectory` to keep an old path |

**DQL strict mode is the behavioral trap.** v4 defaulted to `DQL_STRICT_MODE=true`
(objects are registers); v5 defaults to `false` (objects are maps, merged per field).
To keep v4 semantics set it before sync starts: on 5.2+ with
`.systemParameters(Map.of("DQL_STRICT_MODE", true))`, on 5.0/5.1 with
`execute("ALTER SYSTEM SET DQL_STRICT_MODE = true")` after `create` and before
`getSync().start()`. Semantics: `write-dql` or
<https://docs.ditto.live/sdk/latest/migration-guides/java-v4>.

**On-disk store.** A v4 Android store is not opened by a JVM service; there is no
cross-platform store migration path. Data moves between them by sync. Within 5.x, every
line syncs with every other, so services can upgrade one at a time.

## Before 5.4.0 GA

The 5.4 rows were executed against `5.4.0-preview.1`. On 5.4.0 GA or later, treat the
5.4 facts as expected rather than verified until you have run them: check that the
`linux-musl-x64` binaries capability resolves for your version before relying on it
(it is published for 5.4.0-preview.1; on the 5.3 line only as the separate
`5.3.0-experimental-musl.1` release), and expect Data Streams — still a
public preview — to change without notice. Prefer the API reference for your exact
version, `https://software.ditto.live/java/ditto-java/<version>/api-reference/` (for example `5.3.1`), when it
disagrees with this skill.
