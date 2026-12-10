# Version boundaries

## CAP-19 v4 to v5 migration, API and on-disk store

| Concern | 4.14.6 | 5.0.3 / 5.1.0 | 5.2.0 | 5.3.0-rc.5 |
|---|---|---|---|---|
| Package | @dittolive/ditto | same | same | same exact RC pin |
| Recommended open | inspect v4 types; legacy identity API exists | await Ditto.open(new DittoConfig(id, connect, path)) | positional form, plus config options object | same; native `encryptionKey` option added |
| Query | DQL; disable v3 compatibility before mutations where required | DQL only | DQL only | DQL; numeric grouping behavior changed |
| Start | startSync on legacy instance | sync.start | sync.start | sync.start; RN Data Streams also need open-time opt-in |
| Shutdown | inspect v4 close contract | await close() | await close() | await close(); explicit async resource cleanup added |
| JOIN/composite index/RETURNING/ADVISE | absent | 5.1.0 only | present | present |
| Config systemParameters | absent | absent | options constructor supports it | also gates native RN Data Streams |
| Encryption at rest | inspect v4 platform support | not in this JS surface | not in this JS surface | Node.js, Electron main process and React Native |
| Data Streams | absent | absent | absent in JS | native React Native public preview only |
| Browser disk persistence | none | none | none | none; no native encryption/Data Streams |

## Choosing a version

| Situation | Version |
|---|---|
| New project, no version requested | the latest stable release: `npm view @dittolive/ditto dist-tags.latest`; do not substitute this RC |
| User requests a version (including 4.x or an RC) | that exact version; v4 uses its own types and migration guide |
| This Expo / React Native verification starter | pinned to **5.3.0-rc.5** for RC validation; rebuild both native apps and recheck framework compatibility |
| Existing project | the version in its lockfile; do not upgrade or downgrade unless asked |
| Existing 4.x project, upgrade requested | follow the migration guides below and the store-path notes |

Version numbers from training data, blog posts or older install guides (for example
4.12 or 4.14) are not a default for new code; use 4.x only when the user asks for it.
Write an exact version, not a range. Ignore prerelease tags (`-dev-weekly`, `-preview`,
`-rc`, `-experimental`) unless the user explicitly requests one. Do not silently upgrade
an existing project. The runnable provider/native starter targets 5.x; v4 maintenance uses
its own package types and migration guide. Read the exact published package, not the
repository's unreleased main branch. The test report states which patches actually ran;
this table alone is not execution evidence.

## Relevant 5.3 changes

- Existing subscriptions default to `Normal`; priority is a preference, not a delivery
  guarantee. See [sync](sync.md).
- `DittoEncryptionKey.destroy()` now returns a promise. Await it or use `await using`;
  see [encryption](encryption.md) and [lifetimes](lifetimes.md).
- Native React Native Data Streams require `ngn_data_streams_enabled` at open and active
  sync. Compressed messages expanding beyond 16 MiB close the receiving stream.
- Numerically equal integers and floats now share `GROUP BY` groups and `DISTINCT`
  aggregates, including in arrays/objects; mixed numeric data can produce fewer groups or
  lower counts. Doubled apostrophes work in single-quoted DQL strings. Unrecognized
  backslash escapes remain accepted but are deprecated; escape literal backslashes.
- JS/RN explicit cleanup reduces retained native resources. Web open/close memory growth,
  RN blocking queries, queued callbacks after observer cancellation, and concurrent Ditto
  shutdown handling have fixes. These are upgrade notes, not reasons to omit application
  cleanup or regression tests.
- `mesh_chooser_max_ble_connections` now caps inbound plus outbound BLE connections;
  the older active-client setting is a deprecated fallback. Fleets customizing BLE/Wi-Fi
  Aware discovery identifiers must configure compatible values across peers.

Reuse the existing native persistence path when upgrading and back it up according to
the application's data policy. A default-path change can look like lost data. Test
upgrade and any supported rollback with a copy; never downgrade a production store
merely because the JS compiles. Older index-format restrictions still apply when rolling
back past 5.1. Browser reload loss is unrelated to native migration.

Sources: <https://docs.ditto.live/sdk/latest/migration-guides/node-js-v4>,
<https://docs.ditto.live/sdk/latest/migration-guides/react-native-v4>,
<https://docs.ditto.live/sdk/latest/install-guides/js>, and the
[5.3 draft release notes](https://ditto-248bc0d1-releases-5-3.mintlify.site/release-notes).

## Sources

Published `@dittolive/ditto@5.2.0` and `5.3.0-rc.5` `types/ditto.d.ts` (public API
distributions). The executable fixture retains 5.0.3/5.1.0/5.2.0 coverage and runs a
dedicated RC5 suite; no final 5.3.0 release is claimed.
