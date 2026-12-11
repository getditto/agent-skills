# Error handling

## CAP-16 Errors

Source: [installation troubleshooting](https://docs.ditto.live/sdk/latest/install-guides/c-sharp),
[SDK troubleshooting](https://docs.ditto.live/sdk/latest/deployment/troubleshooting)
and the real-package fixtures.

Ditto's v5 exceptions live in `DittoSDK.Exceptions` and derive from `DittoException`;
catch that (or a specific subclass) rather than `Exception` around SDK calls.

| Symptom | Diagnose and respond |
|---|---|
| Native abort: invalid boolean `--disable-color` | Agent/CI may set `NO_COLOR=1`; normalize to `true` in the launcher or remove it from the child environment; see [diagnostics](observability.md#native-startup-in-agent-and-ci-environments) |
| DllNotFoundException for dittoffi | Verify selected RID, native DLL and transitive native package in the startup executable's output |
| Build error or DittoException "Ditto.Native.Win supports only the win-x64 runtime" (5.2.0+) | Ditto 5.2.0 validates Windows executables at compile time (x86/ARM/ARM64 `PlatformTarget` or RID, or net48 AnyCPU + Prefer32Bit) and checks process architecture in `Ditto.Open`/`OpenAsync`; target x64 / `win-x64` |
| BadImageFormatException | Before 5.2.0 this is the architecture-mismatch symptom; on 5.2.0 it appears only if the targets were not imported and a static FFI member (`Ditto.Version`, `DittoConfig.DefaultDatabaseId`) runs before `OpenAsync`. Target x64; net48 must not prefer 32-bit |
| Compile error for DittoSDK.Store on v4 | v4 keeps those types in the root namespace; establish package version first |
| IDisposable error for v4 observer | Cancel explicitly; v4 observer does not implement IDisposable |
| Invalid DQL | v5 throws `DittoQueryInvalidException` at the `ExecuteAsync` call itself, not from a faulted task, so wrap the call in try/catch; verify query and bound values without logging credentials |
| Server login rejected or temporarily failing | On 5.3.0+, catch `DittoAuthenticationException`; inspect nullable `FailureCode` and replace `CredentialsRejected` credentials rather than retrying them. Treat `RetryableOrUnknown` and null as bounded-retry cases. Raw `ClientInfoJson` may be sensitive; see [authentication](connect.md#cap-04-authentication) |
| Observer stops updating | Check explicit cancellation, handle ownership, signalNext, callback exceptions and UI dispatch |
| Permission denied | Show an actionable state; do not start sync assuming the prompt succeeded |
| Store already open / locked | Check duplicate instances and directory selection |
| MAUI Xcode/workload version error | Install a supported pairing; do not ship a validation bypass as the fix |

Catch narrowly where the application can recover. Top-level UI actions may catch
Exception to render an error state, but service failures should remain observable.
Do not retry syntax errors or rejected credentials forever. Explicitly catch callback
exceptions and complete any awaiting TaskCompletionSource with an error so tests do
not hang. Cancellation of a waiter does not cancel underlying native work.
