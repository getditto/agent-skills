# Preview and platform boundaries

## CAP-20 Preview and platform-specific APIs

Do not infer JavaScript support from another language's version number. In 5.3,
**Data Streams public preview is available only in native React Native** in the JS
package. Node.js, Electron, browsers, Expo web, and Expo Go do not support it. Browser
storage remains memory-only and does not gain native encryption at rest.

### React Native Data Streams (5.3+)

Enable the preview in the configuration **before opening Ditto**, preserve existing
system parameters, and start sync before relying on presence or streams:

```ts
const config = new DittoConfig({
  databaseID,
  connect: { mode: 'smallPeersOnly' },
  systemParameters: { ngn_data_streams_enabled: true },
});
const ditto = await Ditto.open(config);
ditto.setOfflineOnlyLicenseToken(offlineLicense);
ditto.sync.start();
```

The flag is read once at open; setting it later has no effect. Leave `ngn_sync_enabled`
at its default `false` for this preview: document and attachment sync continue on the
existing transports. No TCP listener is required for Data Streams. A development build
containing the RC native module is required; Metro typechecking or an OTA JS update is
not native support.

Use the tested [receiver and sender sessions](../assets/5.3/data-streams.ts). The API uses
`ditto.dataStreams.bindTopic(topic, onNewCandidate, { reliability })` and
`connect(peerKey, topic, continuation, options)`. Reliability values are lowercase
`'reliable' | 'unreliable'`; topic names match `^[a-zA-Z0-9_ ]{1,15}$` and both peers must
agree on reliability.

- Retain the acceptor and every open stream. Closing an acceptor stops new connections
  but does not close existing streams; close the session before closing Ditto.
- Candidates and inbound payloads are callback-scoped. Open a candidate in the callback,
  or call `take()` and close the owned candidate later. Copy `inbound.payload` if retained.
- Connect once and reuse the stream. Check `payload.length <= stream.maxSendSize`.
  `send()` resolves a transport status (`'sent'` is not application acknowledgement);
  `sendAndForget()` has no per-message status. Use `closeAndWait()` for graceful shutdown.
- Let the connecting peer send first; an immediate bind-side reply can race receiver
  readiness. Presence does not prove the remote topic is bound, so retry expected
  connection failures with bounded backoff.
- Compressed messages that expand beyond 16 MiB close the receiving stream. Split larger
  payloads or disable compression. Neither reliability mode guarantees exactly-once
  application processing.

For semantics and two-peer test design use the `data-streams` concept skill or the
[5.3 RC preview guide](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/data-streams).
The fixture typechecks the real RC declarations and provides optional native bind/close
instrumentation. Only a two-device native run establishes byte delivery, reliability,
backpressure, and transport behavior.

### Other boundaries

Browser cannot use native Bluetooth, AWDL, Wi-Fi Aware or arbitrary TCP listeners;
WebSockets are its sync transport. Expo web must use the browser setup, not native
configuration. React Native macOS is a separate CLI target; the Expo iOS/Android starter
does not claim macOS support. Node and Electron expose the Data Streams types for source
compatibility but operations throw unsupported errors.

Sources: `@dittolive/ditto@5.3.0-rc.5` `types/ditto.d.ts`;
[web compatibility](https://docs.ditto.live/sdk/latest/compatibility/js-web) and the
[React Native install guide](https://docs.ditto.live/sdk/latest/install-guides/react-native).
