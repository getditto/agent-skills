# Version Matrix

Version-gated claims in this skill, in one place. Anything not listed here is
version-independent as far as this skill is concerned.

**Confirm the user's SDK line before answering a version-sensitive question.** This skill
targets the same lines as the rest of this repo: **Ditto SDK 4.14.x (LTS), 5.0.x, 5.1.x, 5.2.0 and 5.3.0**.

## Feature and behavior gates

| Claim | Applies to | Notes |
|---|---|---|
| `TRANSPORTS_DISCOVERED_PEERS` system parameter, and the `discovery_hint` / `system:transports_info` pattern for replacing mDNS | **SDK 4.12.0+** | Publicly documented as "supported in SDK version 4.12.0 and later". |
| `mesh_chooser_max_active_ble_clients` replaces `DittoBluetoothLeConfig.maxOutgoing` | Java/Kotlin through 5.2; fallback in 5.3+ | `maxOutgoing` has been **removed** from current Kotlin/Java SDKs. In 5.3+, prefer `mesh_chooser_max_ble_connections`; the old name is used only when the new one is not configured. |
| Combined inbound + outbound BLE cap | **SDK 5.3.0+** | `mesh_chooser_max_ble_connections` caps both directions. Inbound connections beyond the cap are rejected with an at-capacity signal and the connector backs off. |
| **Document hard limit** | Local rejection: 5.1+; replication-diff rejection: 5.2.0 | Earlier releases log oversized local writes. In 5.2.0 an incoming diff that would push the resulting document over its hard limit is dropped; that document needs eviction/re-sync before more updates. See the 5.2.0 release notes below. |
| Wi-Fi Aware transport | **Android API 29+** (Android 10), hardware support required | Below API 29 the SDK logs an error and continues; `startSync()` still succeeds. |
| `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` runtime permissions | **Android API 31+** | Below that, BLE scanning is gated on location permission instead. |
| `NEARBY_WIFI_DEVICES` permission (with `neverForLocation`) | **Android API 33+** | On API 29–32 use `ACCESS_FINE_LOCATION`, and the system location toggle must be on. |
| Bluetooth 5 2M PHY requested | Android only, adapter-dependent | Not implemented in the Apple, BlueZ or WinRT BLE backends. It is a *preference* the controller may decline. |
| **BLE throughput ~20 KB/s vs ~4 KB/s** | **Android 10+ vs below** | Below Android 10 Ditto falls back to chunked BLE GATT at roughly 4 KB/s — 5× slower. This is the most version-sensitive *performance* claim in the skill: if your fleet includes pre-Android-10 devices, size your documents against 4 KB/s. |

## Behavior that varies by SDK, not by version

| Behavior | Where it differs |
|---|---|
| **Transport config validation** | Wasm/browser always rejects P2P transports. On native, **JS and Go throw** on a platform mismatch; Swift, Kotlin/Java, .NET, C++, Rust and Python accept it silently and the transport never starts. |
| **Transport-condition identifiers** | Core, Swift and Kotlin use `BleDisabled` / `NoBleCentralPermission` / `NoBlePeripheralPermission`. The JS SDK renders them `BLEDisabled` / `NoBLECentralPermission` / `NoBLEPeripheralPermission`. |
| **Transport-condition callback availability** | Not exposed by every SDK. Check the SDK skill for your language; fall back to logs where absent. |
| **Config entry point** | A mutable `transportConfig` property, an `updateTransportConfig { … }` closure, or a `setTransportConfig(config)` call, depending on SDK. The *structure* is the same everywhere except that SDKs omit sections their platform cannot use — Swift has no `wifiAware`, Kotlin has no `awdl`. |
| **Extra config sections** | Some SDKs expose platform- or preview-specific sections beyond the core four. |

## Defaults that are not a contract

The per-transport connection budgets, churn interval, and at-capacity backoff behavior
described in [`mesh-formation.md`](mesh-formation.md#connection-caps) rest on **internal
defaults that change between releases**. Exact values are deliberately not documented here —
design for the relative ordering (LAN > P2P Wi-Fi > BLE), not for a count. Only two
parameters are intended for tuning:

- `mesh_chooser_max_ble_connections` (5.3+, combined inbound/outbound cap)
- `mesh_chooser_max_active_ble_clients` (deprecated in 5.3; outgoing-only fallback)
- `mesh_chooser_avoid_redundant_bluetooth`

`mesh_chooser_avoid_redundant_bluetooth` takes effect immediately. The legacy
`mesh_chooser_max_active_ble_clients` is snapshotted at Ditto-instance construction, so
`ALTER SYSTEM` cannot change it at runtime — configure it before the instance is built.
Treat connection-limit settings as startup configuration rather than live tuning.

Do not architect against an exact connection count; it is not a supported contract.

## SDK 5.2.0

- Native WebSockets enable TCP keepalive by default (idle 30s, interval 10s, 3 probes);
  browser/WASM sockets are excluded. Use `transports_websocket_so_keepalive_*` to tune.
- `mesh_chooser_max_wlan_connections` now counts inbound and outbound connections
  together; expect fewer connections than an older release with the same setting.
- Android Wi-Fi Aware fixes multi-peer isolation and reconnect/resource failures;
  BLE falls back to GATT when L2CAP fails. Apple AWDL recovers from transient setup
  failure. These are release-note guarantees; physical-radio verification needs devices.
- `transports_wifi_aware_scan_yield_enabled` is opt-in. It briefly releases data paths
  to permit access-point scans; do not turn it on for every deployment.
- New NGN names: `ngn_data_streams_enabled` and `ngn_sync_enabled`. The older
  `network_enable_ngn` / `replication_over_ngn` aliases are deprecated. Enabling sync
  without streams now fails at sync start. Configure startup values through
  `DittoConfig.systemParameters`, before opening the instance.
- Multicast remains opt-in beta. `diffcaster_fixed_mesh_size` takes effect at startup
  and must match across peers. Multicast sending pauses/resumes with interface loss;
  attachment-request suppression reduces duplicate requests.
- Diagnose with `system:sync_degradations`, `system:metrics`, and on-device support
  bundles; the request function is unavailable in JS Web. Virtual-collection observers
  are generally change-driven, so use explicit polling if a diagnostic needs a timer.

Source: <https://docs.ditto.live/sdk/latest/release-notes-hub/swift> (5.2.0 common changes).

## SDK 5.3.0

- `mesh_chooser_max_ble_connections` caps inbound and outbound BLE connections together.
  Inbound attempts beyond the cap receive an at-capacity rejection and back off. The
  deprecated `mesh_chooser_max_active_ble_clients` remains a fallback only when the new
  setting is absent.
- Wi-Fi Aware recovery improves for stalled attempts, expired discovery, radio role changes
  and link rotation; selection respects reported data-path capacity. BLE fixes repeated bytes
  on partial reads and Linux notification/connection cleanup. IPv6 link-local fixes cover
  Apple peer-to-peer Wi-Fi and affected Windows adapters. These are release-note claims, not
  physical-radio verification by this repository.
- Fleet-specific discovery identity is configurable with `transports_ble_service_uuid`,
  `transports_ble_gatt_characteristic_uuids`, `transports_wifi_aware_service_name` and
  `transports_wifi_aware_passphrase`. All six BLE characteristic UUIDs must be supplied
  together and be distinct. Peers need compatible values to discover/connect over the
  customized transport; plan a fleet-wide migration rather than changing one device.
- `transports_mdns_omit_product_markers` defaults to false. When true, upgraded peers can
  still discover older peers, but older peers cannot discover the renamed upgraded peers.
  Do not enable it during a mixed-version rollout without accounting for that asymmetry.

Source: [5.3.0 draft release notes](https://ditto-248bc0d1-releases-5-3.mintlify.site/release-notes).
