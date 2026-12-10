# New in Flutter SDK 5.3.0-rc.5

From the ditto_live 5.3.0-rc.5 pub package (`lib/src/`). 5.3.0 is a release candidate:
anything here may change before 5.3.0 final. Cross-line tables and migration guidance
remain in [versions.md](versions.md).

- **Subscription priorities.** `registerSubscription` gained an `options:
  SyncSubscriptionOptions(...)` parameter (the call shape is otherwise unchanged,
  so existing code compiles); `SyncSubscription.priority` reads the priority back
  ([sync.md](sync.md#subscription-priorities-530)). The four priorities are
  `high`, `normal` (the default when `options` is omitted), `low` and `bulk`; what
  each means is the `sync-subscriptions` skill if installed, otherwise
  <https://docs.ditto.live/sdk/latest/sync/syncing-data>. Reading `priority`
  throws if the native subscription holds a value this SDK does not know.
- **Preview Data Streams** through `ditto.dataStreams`, native only
  ([preview.md](preview.md#data-streams-530-rc5-native-preview)).
- **Native `execute` is asynchronous without a worker isolate.** 5.2.0 ran each
  call on a per-`Ditto` worker isolate; 5.3.0-rc.5 submits the query to core
  asynchronously on the calling isolate's event loop
  (`dittoffiTryExecStatement`, `bridge/native/store.dart`). Consequences: a slow
  query no longer queues later ones behind it (the `system:data_sync_info` hang
  advice in [sync.md](sync.md#cap-14-sync-status) is unchanged — still bound every
  poll), and `Store.experimentalSkipExecuteIsolateOffload` is retained but has no
  effect (its dartdoc says so).
- **`close()` rejects pending `execute` Futures** instead of leaving them to fail
  on their next pointer use, awaits native shutdown, and no longer tears down the
  native log callback (native logging is process-global across instance shutdown
  on 5.3.0-rc.5; on 5.1.0 and 5.2.0 `close()` cleared `customLogCallback`). Do
  not `await close()` from a `transaction` callback: shutdown may wait for that
  transaction (dartdoc, `ditto.dart`).
- **Classified login failures.** `AuthResponse.exception` can now be a
  `DittoAuthenticationLoginException` whose `failureCode` is
  `credentialsRejected` (replace the token) or `retryableOrUnknown` (retrying may
  succeed), with optional raw webhook JSON in `clientInfoJson`
  ([connect.md](connect.md#cap-04-authentication-and-identity)).
- **`setExpirationHandler` is safe to replace.** Registering a new handler now
  frees the old registration instead of leaking it, and the swap cannot let the
  old handler's cancellation clobber the new provider (source, `auth.dart`);
  on 5.2.0 replacing a handler leaked the previous native registration.
- **Hot-restart-safe callback delivery.** Store-observer, auth-expiration and
  transport-condition callbacks are delivered through Dart receive ports posted
  with `Dart_PostCObject` instead of `NativeCallable.listener` trampolines, so a
  registration orphaned by a hot restart drops late ticks instead of aborting the
  VM (source, `bridge/native/store.dart:255-285`, `bridge/native/auth.dart`).
  The directory-lock behavior on hot restart is unchanged
  ([SKILL.md](../SKILL.md#object-lifetimes-and-retention)).
- **Apple Swift Package Manager.** The package ships `ios/ditto_live/Package.swift`
  and `macos/ditto_live/Package.swift` (a `DittoCore` binary target from
  software.ditto.live, macOS 12 platform in the manifest); CocoaPods is still
  supported ([setup.md](setup.md#ios-and-macos-cocoapods-and-swift-package-manager)).
  The macOS debug build was executed with a Podfile present; the iOS SPM build was not.

## Behaviour that changed between lines

| Behaviour | 5.0.x | 5.1.0 | 5.2.0 | 5.3.0-rc.5 | Evidence |
|---|---|---|---|---|---|
| V1 observer without `onChange` starts | at registration | on first `listen` | on first `listen` | on first `listen` | executed (≤5.2.0); source (5.3.0-rc.5) |
| V1 observer, and `SyncSubscription`, `isCancelled` after `close()` | `false` | `true` | `true` | `true` | executed (≤5.2.0) |
| V1 `cancel()` after `close()` | throws `DittoClosedException` | no-op | no-op | no-op | source |
| `close()` resets `DittoLogger.customLogCallback` | no | yes | yes | no: native logging is process-global across instance shutdown | source (5.3.0-rc.5, `ditto.dart`); executed (≤5.2.0) |
| `setAllPeerToPeerEnabled(false)` | leaves AWDL / Wi-Fi Aware on | correct | correct | correct | source |
| `execute` on native | new isolate per call | per-`Ditto` worker isolate | worker isolate | asynchronous on the calling isolate, no worker isolate | source (5.3.0-rc.5, `bridge/native/store.dart`) |
| `logout()` | logs out | also stops sync | also stops sync; `cleanup` | also stops sync; `cleanup` | source |
| Default persistence root | Documents | Documents | Application Support (reads an existing Documents store in place) | same (source: unchanged in 5.3.0-rc.5) | executed (5.1.0 → 5.2.0; a fresh 5.2.0 open on macOS only) |
| Web: enabling a P2P transport throws from | `updateTransportConfig` | `updateTransportConfig` | `sync.start()` | not run | executed |
| `experimental.passphrase` | accepted | accepted | rejected with `DittoException` | rejected (source: the validation is unchanged) | executed |
| Hot restart, re-open of the same directory | `File already locked` | `Ditto.open` hangs | `File already locked` | not run | executed (macOS) |
| Hot restart, orphaned V1 observer on a remote change | no crash | crashes | no crash | no crash by source (hot-restart-safe ports, `bridge/native/store.dart`) | executed (macOS) |
| `ConnectionType` values | 4 | 5 (`multicast`) | 5 | 5 | executed |
| Android build with AGP 9 | builds | fails at `:ditto_live:checkDebugAarMetadata` without the compileSdk override | same | not run | executed ([setup.md](setup.md#android-gradle)) |
| iOS Simulator x86_64 link | builds | `Framework 'DittoCore' not found` without the Podfile fix (5.1.0: inferred from the podspec; its simulator builds used the fix) | same (executed) | not run | [setup.md](setup.md#ios-and-macos-cocoapods-and-swift-package-manager) |
| macOS podspec minimum | 10.11 | 11.0, arm64 | 11.0, arm64 | 11.0, arm64; SPM manifest says 12 | source |
