# data-streams

Agent skill explaining **Ditto Data Streams**, the preview API for low-latency,
bidirectional raw-byte channels between two reachable peers over named topics. It covers
the concepts and lifecycle for every SDK that has the API; per-language spelling lives in
the SDK skills.

**Language-agnostic.** Per-language code: [`kotlin-sdk`](../kotlin-sdk/references/data-streams.md),
[`swift-sdk`](../swift-sdk/references/data-streams.md), [`flutter-sdk`](../flutter-sdk/references/preview.md#data-streams-530-native-preview),
[`js-react-native`](../js-react-native/SKILL.md#data-streams-public-preview-native-53)
and [`java-sdk`](../java-sdk/references/data-streams.md).

## What's inside

| File | Contents |
|---|---|
| `SKILL.md` | What streams are and are not, the seven-step lifecycle, reliability, send modes, setup, anti-patterns, routing |
| `references/lifecycle-and-ownership.md` | Every handle, who closes it, candidates and `take()`, receive-callback rules, shutdown order |
| `references/reliability-and-delivery.md` | Reliable vs unreliable, send statuses, backpressure, `maxSendSize`, arguments, compression |
| `references/setup-and-transports.md` | NGN switches (environment variables and 5.2.0 `systemParameters`), transports, presence discovery, platform notes |
| `references/troubleshooting.md` | Observed error strings and what fixes them |
| `examples/patterns.md` | Telemetry (docs quickstart), whiteboard (two topics, role by key order), push-to-talk (unreliable fan-out with send deadlines) |
| `best-practices.md` | Twelve rules before writing code |

## Supported versions

| SDK | Data Streams available | How |
|---|---|---|
| Kotlin | 5.2.0 and later (current docs floor); classes also present in earlier fixtures | `@file:OptIn(com.ditto.kotlin.PreviewDataStreams::class)`, `ditto.dataStreams` |
| Swift | 5.2.0 and later | `@_spi(PreviewDataStreams) import DittoSwift`, `ditto.dataStreams` |
| Flutter | Native platforms in 5.3.0 and later | Normal import, `ditto.dataStreams`; Flutter Web `bindTopic`/`connect` throw `UnsupportedError` |
| React Native | 5.3.0 and later | Normal import, `ditto.dataStreams` |
| Java Server | 5.4.0-preview.1 (5.4.0 GA not yet released) | Normal import, `ditto.getDataStreams()`; on by default, disable with `systemParameters(Map.of("ngn_data_streams_enabled", false))` |
| Browser JavaScript / Node.js | Not supported; source-compatible types may exist, but operations throw unsupported errors | — |

Status: **Public Preview**, "may receive breaking changes without notice"
(<https://docs.ditto.live/sdk/latest/sync/data-streams>). Last verified: 2026-12-23.

## Verification

Claims marked **executed** come from two-peer fixtures that run two Ditto instances in one
process over a TCP loopback listener with NGN enabled:

- `tests/kotlin-sdk/minimal-app/src/test/kotlin/DataStreamsTest.kt` (JVM; CI matrix
  5.0.3 / 5.1.0 / 5.2.0 — see `tests/kotlin-sdk/README.md` for which versions the Data
  Streams tests apply to).
- `tests/swift-sdk/Tests/SwiftSDKSkillTests/DataStreamsTests.swift` (macOS, 5.2.0; compiled
  only when the fixture is pinned to 5.2.0).
- `tests/flutter-sdk/minimal_app/integration_test/probes/v53/data_streams_53_test.dart`
  (macOS, 5.3.0): setup guards, use-after-close and a reliable two-way round-trip.
  The Chrome probe separately verifies the Web `UnsupportedError` boundary.
- `tests/java-sdk/minimal-app/src/test54/java/probes/DataStreamsTest.java` and the
  `samples/DataStreamSamplesTest.java` beside it (JVM, 5.4.0-preview.1, no NGN
  configuration): the same lifecycle claims, plus `DISABLED_AT_STARTUP` when
  `ngn_data_streams_enabled` is false, compression round-tripping on a reliable topic and
  rejected with `CONNECTION_REJECTED` on an unreliable one (`samples/DataStreamCompressionSamplesTest.java`), and an
  acceptor-side `getArguments()` that returns `null` when none were sent.

The Kotlin and Swift fixtures prove: bytes round-trip both ways on one reliable stream; `sendAndForget`
delivers; the monitoring overload reaches `Sent`; `closeSync`/`closeAndWait` is
`ClosedByRemote` on the other side; reliability mismatch is rejected; a borrowed candidate
is unusable after its callback while a taken one works; closing the acceptor leaves open
streams alive and new connects fail; invalid topics are rejected; one acceptor per topic;
arguments travel both ways; the receive callback is not on the main thread.

Docs-sourced claims cite <https://docs.ditto.live/sdk/latest/sync/data-streams>. React Native
availability, Flutter/React Native callback threading and the 5.3 compressed-message 16 MiB
expanded size limit are documentation/declaration-sourced unless a fixture explicitly says otherwise.
Patterns labelled "reference app" describe Ditto's whiteboard and push-to-talk sample apps
and are design guidance, not SDK contracts.

Not verified by the concept skill's two-peer fixtures: multi-hop streams through an
intermediate peer; Flutter or React Native device-to-device streams; Android-to-Android or
Apple-to-Android streams over Bluetooth LE or Wi-Fi Aware; behaviour under
`ngn_sync_enabled = true`. Compilation, same-process runtime and physical-radio evidence are
separate evidence levels.
