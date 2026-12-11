# Test the shipped assets

## CAP-18 Testing

The repository's test harness copies the exact published assets into
an ignored fixture directory before typechecking and executing them. It verifies
local CRUD, observer delivery and cancellation, rollback, indexing, attachments,
eviction, persistence, runtime races, and React lifecycle behavior. A dedicated 5.3.0 suite
checks priority, encryption/recovery, classified login errors and explicit cleanup without
running those APIs against older packages. Browser tests run actual WASM in Chromium,
including 5.3.0 native-feature rejection. Mobile checks compile the same provider and native
UI plus 5.3.0 probe instrumentation, bundle with Metro, run Expo prebuild, and inspect
generated native config.

Keep evidence tiers separate: TypeScript is not native compilation; prebuild is not
permission acceptance; a simulator is not Bluetooth/AWDL/Wi-Fi Aware proof. Run the
physical-device acceptance checklist in the platform skill for radio/background claims.
The harness reads credentials from the environment (CI variables) or a gitignored
local file. Fail an expected integration job when its license is absent;
do not turn it into a green skipped test. Never commit credentials into generated apps.

On Node 22 with Ditto 5.3.0, a pending native asynchronous store operation can leave
Node's event loop with no referenced handle after sync stops. The repository's Node
launchers therefore preload `keep-alive.mjs`, whose root test hook clears the timer on
exit. This is a test-harness workaround, not an application fix: an application that
has no other active handle can still exit with an unsettled store promise. Keep that
runtime limitation separate from test results and do not describe the workaround as
proof that the SDK retains the event loop.

## Sources

Published `@dittolive/ditto@5.2.0` and `5.3.0`, `types/ditto.d.ts` (public API
distributions). Examples use the same packages in the executable fixture.
