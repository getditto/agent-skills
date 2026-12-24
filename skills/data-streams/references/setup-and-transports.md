# Setup and transports

Sources: <https://docs.ditto.live/sdk/latest/sync/data-streams>; the Kotlin 5.2.0,
Swift 5.2.0, Flutter 5.3.0, React Native 5.3.0 and Java Server 5.4.0-preview.1
declarations; **executed** items come from the two-peer fixtures.

## Enable NGN before the instance exists

Data Streams run over Ditto's **next-generation networking (NGN)**. On the Swift, Kotlin,
Flutter and React Native SDKs (5.2/5.3) it is off by default and must be enabled **before**
the `Ditto` instance is constructed (the Java Server SDK 5.4 is the exception: on by
default — see the platform notes below); changing it afterwards
has no effect (<https://docs.ditto.live/sdk/latest/sync/data-streams>). Before 5.2.0, use these names (deprecated aliases in 5.2.0):

| Switch | Meaning | Recommended in the preview |
|---|---|---|
| `network_enable_ngn` / `DITTO_NETWORK_ENABLE_NGN` | turns on the NGN transport Data Streams use; **required** | `true` |
| `replication_over_ngn` / `DITTO_REPLICATION_OVER_NGN` | moves document and attachment sync onto NGN too | `false`: keep document sync on the stable transports |

Two ways to set them:

1. **Environment variables, including as deprecated aliases in 5.2/5.3.** Android:
   `Os.setenv(name, value, true)` in `Application.onCreate()` before `DittoFactory.create`.
   JVM: the process environment (the fixture sets them on the Gradle test task, executed).
   Apple: `setenv` before `Ditto.open`. Prefer `systemParameters` on 5.2+.
2. **`systemParameters` in the config, 5.2.0 and later.** Set
   `"ngn_data_streams_enabled"` to true in the existing `DittoConfig`; the same setting
   applies to Kotlin, Swift, native Flutter and React Native. Leave `"ngn_sync_enabled"`
   at its default false for streams-only use. The parameter is read once when Ditto opens.

`replication_over_ngn` must be **the same on every peer that replicates documents** with
each other; the reference apps that set it `true` do so on every peer. Mixed settings
split the mesh for document sync even though streams still work.

## Transports

- **No TCP listener is required.** Ditto's peer-to-peer transports are on by default, so for
  Data Streams alone `sync.start()` is enough. Enable `listen.tcp` when an explicit TCP
  topology needs it, and know that a listener exposes the app on the network
  (<https://docs.ditto.live/sdk/latest/sync/data-streams>).
- **Modify the current transport config; never construct a new one.** A fresh config has
  every transport disabled (<https://docs.ditto.live/sdk/latest/sync/data-streams>). The SDKs
  expose an update-in-place call that hands you a copy of the live config.
- Streams follow whatever link the mesh has: LAN, Wi-Fi Aware, Bluetooth LE, or an explicit
  TCP connection. The fixtures use a TCP loopback listener plus `connect.tcpServers` with
  LAN discovery off (executed); the push-to-talk app runs Wi-Fi Aware with the TCP listener
  on so multihop presence keeps working. Radio choice and permissions are the
  `ditto-mesh-networking` skill's territory.

## Discovery and sync

- **Start sync before relying on presence.** The sender finds the receiver's **peer key**
  (API spelling is SDK-specific) in the presence graph; the fixtures wait until each side lists the other
  in `remotePeers` before connecting (executed).
- Presence proves reachability, **not** that the topic is bound. Early connects fail with
  `Rejected(HandshakeTimedOut)`; retry with bounded backoff.
- Do not call `connect` **inside** a presence callback. Copy the peer key out and connect
  from your own task or coroutine (<https://docs.ditto.live/sdk/latest/sync/data-streams>).
- Reference-app pattern for two peers that both bind and both see each other: pick the
  role by **ordering the peer keys** (the lower key connects, the higher key only accepts),
  so exactly one stream exists per topic and pair.

## Platform notes

- **Android:** API 24+, the SDK's normal Bluetooth/Wi-Fi permissions; Wi-Fi Aware needs
  hardware support and API 29+. Multicast transport (separate beta) has its own
  permissions from 5.2.0 (`requiredMulticastPermissions`). Details:
  `kotlin-sdk/references/transports.md`.
- **Apple (5.2.0+):** `@_spi(PreviewDataStreams) import DittoSwift`. With NGN enabled,
  `sync.start()` synchronously spawns the UDP transport and needs more stack than a Swift
  cooperative thread offers in debug builds; the Ditto reference app and the fixture call
  it on a dedicated 64 MB-stack thread (executed on 5.2.0). Details:
  `swift-sdk/references/data-streams.md`.
- **Native Flutter (5.3.0+):** normal `ditto_live` import and `ditto.dataStreams`; set the
  system parameter before `Ditto.open`. Flutter Web exposes source-compatible types but
  `bindTopic` and `connect` throw `UnsupportedError`.
- **React Native (5.3.0+):** normal JavaScript SDK import and `ditto.dataStreams`; no SPI or
  file-level opt-in. This native capability does not make Data Streams available in browser
  JavaScript or Node.js. Details: `js-react-native/SKILL.md`.
- **JVM (Kotlin):** the same `com.ditto:ditto-kotlin` API with the `ditto-binaries` classifier;
  environment variables are the way to enable NGN below 5.2.0.
- **Java Server (5.4.0-preview.1; GA not yet released):** `ditto.getDataStreams()` with a normal import and no opt-in.
  NGN Data Streams are **on by default** (executed on 5.4.0-preview.1 with no
  configuration); `systemParameters(Map.of("ngn_data_streams_enabled", false))` turns
  them off, and `bindTopic`/`connect` then fail with `DISABLED_AT_STARTUP`. Details:
  `java-sdk/references/data-streams.md`.

## SDK 5.2.0+ parameter names

For 5.2.0 and 5.3.0, prefer `ngn_data_streams_enabled = true` and `ngn_sync_enabled = false`
in `DittoConfig.systemParameters` before open. The older `network_enable_ngn` and
`replication_over_ngn` names used in pre-5.2 recipes remain deprecated aliases.
Enabling `ngn_sync_enabled` without `ngn_data_streams_enabled` now makes sync start
fail. Keep document sync on the legacy path unless the deployment deliberately enables
NGN sync on all required peers. This does not make Data Streams generally available;
the preview status and per-language gates still apply. Source: <https://docs.ditto.live/sdk/latest/release-notes-hub/swift> (5.2.0 common changes).
