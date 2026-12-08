# .NET MAUI

## Contents

- [Ditto version and project layout](#ditto-version-and-project-layout)
- [Permissions and lifecycle](#permissions-and-lifecycle)
- [Android window recreation](#android-window-recreation)
- [Release validation](#release-validation)

Sources: [Ditto installation and permissions](https://docs.ditto.live/sdk/latest/install-guides/c-sharp),
[MAUI quickstart](https://docs.ditto.live/sdk/latest/quickstarts/dotnet-maui), and
published 5.2.0 platform assemblies. The helper lives in DittoSDK.Sync.

## Ditto version and project layout

**Use Ditto 5.2.0 or later.** Before 5.2.0, .NET 10 Android apps (which resolve
Xamarin.Kotlin 2.x) abort at startup with "Built-in class kotlin.Any is not found";
5.2.0 also fixed an armeabi-v7a open crash and a RequestPermissionsAsync
background-thread crash. `create-app.py` rejects older versions for MAUI. See
[project generation](project-generation.md) for the generator's framework and SDK flags,
and keep the .NET SDK's Xcode validation enabled.

Keep Ditto logic in a plain `netX.0` class library that both the MAUI app and an xUnit
project reference; a test project cannot reference the MAUI app itself. Reference the
`Ditto` package from the library **and** the MAUI app: the library compiles against
Ditto's .NET assembly, while the app deploys the platform assemblies and native assets.
`DittoSyncPermissions` exists only in the mobile assemblies, so call it from the MAUI
app and pass it to the library as a `Func<Task<bool>>`, as the starter does.

## Permissions and lifecycle

For an existing app, copy the exact Ditto declarations from the starter rather than
reconstructing them from prose:

- [AndroidManifest.xml](../assets/templates/maui/Platforms/Android/AndroidManifest.xml):
  Bluetooth, network and location declarations for the relevant Android API ranges.
- Apple Info.plist for [iOS](../assets/templates/maui/Platforms/iOS/Info.plist) and
  [Mac Catalyst](../assets/templates/maui/Platforms/MacCatalyst/Info.plist):
  `NSBluetoothAlwaysUsageDescription`, `NSLocalNetworkUsageDescription`, and
  `NSBonjourServices` including `_http-alt._tcp.`.
- [Mac Catalyst Entitlements.plist](../assets/templates/maui/Platforms/MacCatalyst/Entitlements.plist):
  sandbox network-client/server and Bluetooth entitlements.

Check declarations against the selected transports and app needs. Declarations alone do
not grant runtime permission. The required sequence is OpenAsync → main-thread permission
request → check returned bool → start sync. Android's DittoSyncPermissions helper needs
initialized native transports. Use this exact mobile-only call from the MAUI app:

<!-- source: assets/templates/maui/MainPage.cs -->
```csharp
#if ANDROID || IOS || MACCATALYST
        return MainThread.InvokeOnMainThreadAsync(() => DittoSyncPermissions.RequestPermissionsAsync());
#else
        return Task.FromResult(true);
#endif
```

The shared adapter opens first and receives this permission delegate. It asks only when
EnablePeerToPeerRadios is true; the MAUI template's appsettings.json sets it (the Settings
class itself defaults to false, so a config file without the key turns radios off). A denial
is not fatal: the store stays open, Bluetooth and Wi-Fi peer-to-peer transports are turned
off, LAN and server sync still start, and the status line keeps showing the denial
(`TaskStore.PermissionsDenied`). Offer a way to request again rather than treating the first
answer as final. Windows builds must not reference the mobile-only helper.

UI updates go through the page's `IDispatcher.Dispatch`, which returns false when it
cannot accept work; the starter turns that into the exception the store's back-pressure
needs (see [observers](observers.md)). The starter owns its view model per window and
stops it on destruction. Do not keep restarting the instance for each page appearance.

The starter does not promise continuous background sync. If required, follow the
official Android foreground-service setup (including notification resources/runtime
permission) and, on iOS/Mac Catalyst, add `bluetooth-central` and `bluetooth-peripheral`
to `UIBackgroundModes`; Ditto logs a warning naming them when BLE runs without them.
Verify background behavior on hardware.

## Android window recreation

On Android a window can be destroyed and recreated in the same process (Back then
relaunch, or the system reclaiming the activity), and the new window's `CreateWindow` and
`OnAppearing` run *before* the old window's `Destroying`. `OpenAsync` retries a locked
directory only briefly (about a second on a 5.2.0 emulator) and then throws
`DittoPersistenceDirectoryLockedException`, so a slow teardown leaves the new window
without a store. The starter's `App` therefore stops the previous page's store before
the new page starts; keep that ordering if you restructure it. If you move the store to an
app-scoped service, make its start and stop re-entrant (a stop must allow the next start)
and create window-owned pages per window rather than reusing singleton pages or Shell.

## Release validation

Compile all advertised targets and execute at least the intended deployment target.
Check a real device for permission denial/retry, app suspension/resumption, BLE/AWDL/
Wi-Fi Aware and background behavior. Emulator success is insufficient for radio claims.
Test trimming/AOT and serializer behavior in the actual release artifact; the baseline
Apple starter uses MtouchLink=None instead of an invalid PublishTrimmed=false setting.
