# Preview and platform-specific APIs — Flutter

## Contents

- [CAP-20 Preview APIs](#cap-20-preview-apis)
  - [Not in the Flutter SDK](#not-in-the-flutter-sdk)
- [APIs available only on some platforms of this SDK](#apis-available-only-on-some-platforms-of-this-sdk)
- [Data Streams (5.3.0-rc.5, native preview)](#data-streams-530-rc5-native-preview)

## CAP-20 Preview APIs

Preview APIs can change or disappear in any release without notice. Each entry names the
opt-in and the first version.

| API | Since | Opt-in | Stable alternative |
|---|---|---|---|
| `Store.registerObserverV2`, `Store.registerObserverWithSignalNext`, `StoreObserverV2` | 5.1.0 | `@experimental` (`package:meta`): each use needs `// ignore: experimental_member_use` under `flutter analyze --fatal-infos` | `registerObserver` (V1) |
| `Store.experimentalSkipExecuteIsolateOffload` | 5.1.0 | `@experimental` static setter | the default worker isolate |
| Multicast transport, `config.peerToPeer.multicastBeta` and `ConnectionType.multicast` | 5.1.0 | Off by default; "in private beta and should only be used in coordination with Ditto support" (dartdoc of `MulticastBetaConfig`) | the other peer-to-peer transports |
| Data Streams, `ditto.dataStreams` | 5.3.0-rc.5 | `@experimental` (no import or annotation opt-in) plus the `ngn_data_streams_enabled` system parameter at open; native only ([below](#data-streams-530-rc5-native-preview)) | document sync |

From `lib/src/store/store.dart`, `transport_config.dart` and
`presence/presence_graph.dart` @ `sdk-release-5.1.0` and `sdk-release-5.2.0`; none exists
in 5.0.4. Observers: [observers.md](observers.md#registerobserverv2-510), executed on
macOS and (signal-next) Chrome. Multicast was not executed here; which deployments it
suits is the `ditto-mesh-networking` skill if installed, otherwise
<https://docs.ditto.live/sdk/latest/sync/customizing-transport-configurations>. On iOS
and Android a multicast change applies only after `sync.stop()` and the next
`sync.start()` (dartdoc of `MulticastBetaConfig`).

### Not in the Flutter SDK

- **Encryption at rest: no supported API.** `DittoConfigExperimental.passphrase` is
  documented in the dartdoc as "undocumented and for internal use only" (5.0.4, 5.1.0)
  and "retained for configuration compatibility" (5.2.0). Executed (macOS, debug):
  `Ditto.open` with a passphrase succeeded on 5.0.4 and 5.1.0 (whether the store was
  encrypted was not checked) and failed on 5.2.0 with
  ``DittoException(Invalid DittoConfig: Passphrase-based encryption is no longer supported. Remove the `experimental.passphrase` entry from the Ditto config and use an encryption key instead.)``.
  5.2.0 exports `DittoEncryptionException` and `DittoEncryptionErrorReason`, but
  `DittoConfig` has no field for a key, so they cannot be produced from Dart. Do not set
  a passphrase. The docs list app-level encryption at rest (`DittoConfig.encryptionKey`)
  for Swift and Kotlin 5.2+ only, with other SDKs planned
  (<https://docs.ditto.live/sdk/latest/sync/encryption-at-rest>).
- **A sync-status API**: use `commitID` and `system:data_sync_info`
  ([sync.md](sync.md#cap-14-sync-status)).
- **A disk-usage API**: use `system:system_info`
  ([observability.md](observability.md#disk-usage)).

## APIs available only on some platforms of this SDK

Detect the platform at run time with `kIsWeb` first, then `Ditto.currentPlatform`, never
`defaultTargetPlatform` ([setup.md](setup.md#gate-platform-code-with-kisweb-then-dittocurrentplatform)).

| API | Where it does something | Elsewhere |
|---|---|---|
| `ditto.dataStreams` (5.3.0-rc.5+) | Native: streams bytes between peers ([below](#data-streams-530-rc5-native-preview)) | Web: types compile, operations throw `UnsupportedError` (executed, Chrome); closing the endpoint is a no-op |
| `config.peerToPeer.awdl` | iOS, macOS | — |
| `config.peerToPeer.wifiAware` | Android | — |
| `config.peerToPeer.bluetoothLE`, `lan` | iOS, Android, macOS, Linux, Windows | Web: enabling one throws `DittoException` ([web.md](web.md#web-differences)) |
| `DittoSyncPermissions` (5.1.0+) | Android: lists the runtime permissions Ditto needs | `requiredPermissions()` is `[]` on web (executed); see [setup.md](setup.md#android-runtime-permissions) |
| `ditto.observeTransportConditions` (5.1.0+) | Native and web both have a bridge for it (source); executed on macOS only: no event within 5 s with peer-to-peer off | [transports.md](transports.md#transport-conditions-510) |
| File-path attachments, `Attachment.copyToPath`, `DittoLogger.exportLogs` | Native | Web: fail or throw ([web.md](web.md#web-differences)) |
| `Store.experimentalSkipExecuteIsolateOffload` | Native | No effect on web |
| A persistent store | Native | Web: in memory, empty after a page load ([web.md](web.md#in-memory-store-and-reload)) |

## Data Streams (5.3.0-rc.5, native preview)

Data Streams carry raw bytes between two peers on a named topic, outside document
sync: payloads are not persisted, not replicated, not queryable, and there is no
application-level acknowledgement. Concepts (topics, reliable vs unreliable,
candidates, backpressure, NGN) are the `data-streams` skill if installed, otherwise
<https://docs.ditto.live/sdk/latest/sync/data-streams>. This section is the Dart
surface only.

**Native only.** Flutter Web exports the same types for source compatibility, but
`bindTopic` and `connect` throw `UnsupportedError: Ditto Data Streams are not supported
by the JavaScript Ditto SDK.`; closing the endpoint is a no-op (executed, Chrome,
5.3.0-rc.5). Gate with `kIsWeb`.

**Setup, in order** (each step is enforced by a probe):

1. **Turn the streams on at open.** The `ngn_data_streams_enabled` system parameter
   (`DittoConfig.systemParameters`, 5.2.0+) is read once, when the `Ditto` instance
   opens; setting it later has no effect. Keep any other system parameters.
2. **Start sync.** Streams need an active sync session; the acceptor side needs
   presence to be discoverable. A TCP listener is *not* required — the default
   peer-to-peer transports carry Data Streams.
3. **Bind or connect** through `ditto.dataStreams` (throws `DittoClosedException`
   after `ditto.close()`).

If either requirement is missing, the first `bindTopic`/`connect` throws
`DittoException(Data Streams require the ngn_data_streams_enabled system parameter
and an active sync session. Enable Data Streams before sync.start().)` — both
conditions are named in one message (executed, macOS, 5.3.0-rc.5).

<!-- snippet: flutter-data-streams-1 -->
<!-- Generated by scripts/sync-snippets.py from code CI runs. Edit the marked source, not this block. -->
```dart
/// Opens Ditto with the preview Data Streams system parameter. The parameter
/// is read once, at open: setting it later has no effect.
Future<Ditto> openWithStreams(DittoConfig config) async {
  return Ditto.open(
    DittoConfig(
      databaseID: config.databaseID,
      connect: config.connect,
      persistenceDirectory: config.persistenceDirectory,
      systemParameters: {
        ...config.systemParameters,
        'ngn_data_streams_enabled': true,
      },
    ),
  );
}
```
<!-- /snippet -->

The core types (all `@experimental`, so `// ignore: experimental_member_use` under
`flutter analyze --fatal-infos`; no special import):

| Type | Role |
|---|---|
| `DataStreamsEndpoint` | `ditto.dataStreams`; owns every acceptor, candidate, stream and send operation; `close()` tears them all down |
| `DataStreamAcceptor` | `bindTopic(topic, {reliability, onNewCandidate})`; `topic` and `reliability` read back; `close()` unbinds, existing streams stay open |
| `DataStreamCandidate<Args>` | callback-scoped: `open({arguments, onReceive})` inside the callback, or `take()` to own it later |
| `DataStream` | `send(payload)` → `Future<DataStreamSendStatus>`, `sendWithOperation`, `sendAndForget`, `maxSendSize`, `peerKey`, `topic`, `waitUntilClosed()`, `closeAndWait()`, `close()` |
| `DataStreamInbound` | the receive callback's argument: `.payload` (a copy) |
| `DataStreamReliability` | `reliable` (default; ordered or the connection fails) or `unreliable` |
| `DataStreamStatus` / `DataStreamSendStatus` | `open`/`closedByRemote`/`closedByLocal` and `unknown`/`pending`/`sent`/`failed`/`cancelled` |

`connect<T>({peerKey, topic, requestCompression, reliability, timeoutMs,
arguments, continuation})` takes the peer's key (from presence), and the
continuation opens the stream inside the callback; the candidate is closed after
it returns unless moved with `take()`. The connecting peer can send as soon as
`connect` returns; the binding peer must not: it should wait for the peer's first
message (a send right after opening can be lost even on a reliable stream).

<!-- snippet: flutter-data-streams-2 -->
<!-- Generated by scripts/sync-snippets.py from code CI runs. Edit the marked source, not this block. -->
```dart
final acceptor = listener.dataStreams.bindTopic(
  'sensor_data',
  reliability: DataStreamReliability.reliable,
  onNewCandidate: (candidate) {
    // Open inside the callback: the candidate is closed when the
    // callback returns, but the stream is parented to the endpoint.
    late final DataStream stream;
    stream = candidate.open(
      onReceive: (inbound) {
        received.add(inbound.payload);
        // Reply only after the connecting peer has sent: a message
        // sent right after opening can be lost, even when reliable.
        unawaited(
          stream
              .send(_bytes('ack'))
              .then<void>((_) {}, onError: (Object _, StackTrace _) {}),
        );
      },
    );
    serverStreams.add(stream);
  },
);
```
<!-- /snippet -->

The excerpt is from the executed two-peer probe (macOS, 5.3.0-rc.5, two instances
in one process over TCP loopback): `received` collects payloads, `serverStreams`
keeps the streams open, and `_bytes` is `Uint8List.fromList(utf8.encode(...))`.
`connect` can fail while the receiver is still binding the topic: retry it rather
than treating the failure as fatal.

Rules worth keeping:

- A topic must match `^[a-zA-Z0-9_ ]{1,15}$`.
- The connecting peer's `reliability` must match the topic's, or the connection
  is rejected.
- Check `payload.length <= stream.maxSendSize` before sending; unreliable streams
  cap it near one network packet.
- `send`'s `sent` status is a transport result, not proof the receiver's app
  processed the payload.
- Receive callbacks must return quickly; copy `.payload` only if you retain it.
- Close your session (acceptor, streams, candidates) before closing the `Ditto`
  instance; `ditto.close()` also closes the endpoint and everything derived from
  it (source, `ditto.dart`).
