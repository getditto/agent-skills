# Swift SDK 5.3.0-rc.5 changes

5.3.0-rc.5 is a **release candidate**: anything here may change before 5.3.0
final. 5.2.0 remains the latest stable baseline this skill documents
([sdk-5.2.md](sdk-5.2.md)); for a new app resolve the latest stable SwiftPM
release. Cross-line tables and migration guidance stay in
[versions.md](versions.md).

## Contents

- [Subscription priorities (CAP-07, CAP-14)](#subscription-priorities-cap-07-cap-14)
- [Nonblocking async execution and login (CAP-04, CAP-08)](#nonblocking-async-execution-and-login-cap-04-cap-08)
- [Classified authentication errors (CAP-04, CAP-16)](#classified-authentication-errors-cap-04-cap-16)
- [Swift login deprecations](#swift-login-deprecations)
- [Attachment error behavior (CAP-12, CAP-16)](#attachment-error-behavior-cap-12-cap-16)
- [Related 5.3 changes owned elsewhere](#related-53-changes-owned-elsewhere)
- [Evidence and limits for 5.3.0-rc.5](#evidence-and-limits-for-530-rc5)

## Subscription priorities (CAP-07, CAP-14)

`registerSubscription(query:arguments:options:)` accepts a
`DittoSyncSubscriptionOptions`; the existing overloads are unchanged, so
existing code compiles:

```swift
let options = DittoSyncSubscriptionOptions(priority: .high)   // or options.priority = .high
let subscription = try ditto.sync.registerSubscription(
    query: "SELECT * FROM cars WHERE mileage > :minimum",
    arguments: ["minimum": 100],
    options: options
)
subscription.priority    // .high — reads the effective value back
```

- `DittoSyncSubscriptionPriority` has four cases: `.high`, `.normal`, `.low`
  and `.bulk`. Registering without options (or with `options.priority == nil`,
  the default of a fresh `DittoSyncSubscriptionOptions()`) selects `.normal`,
  and `subscription.priority` reports `.normal`.
- Both the dictionary and the `Codable` argument overloads accept the same
  options value (executed on 5.3.0-rc.5).
- **There is no priority mutation.** Changing priority means `cancel()` on the
  old registration and registering a replacement with the new priority; each
  handle still reports its own requested value (executed on 5.3.0-rc.5).
- Level semantics, duplicate-query resolution, receiver preference, monitoring and
  starvation caveats belong to the `sync-subscriptions` skill's
  [priority reference](../../sync-subscriptions/references/priority.md) when installed,
  or the [5.3 RC priority guide](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/subscription-priority).
  This file owns only the Swift call shape above.

## Nonblocking async execution and login (CAP-04, CAP-08)

On 5.2.0 and earlier, `store.execute` and `auth.login` were `async` but could
block their caller's thread while contending on the store lock or waiting for
an HTTP response. On 5.3.0-rc.5 both yield the caller: an `@MainActor` caller
observed its main queue running timers while a write transaction held the store
lock and while `login` awaited a delayed HTTP response (executed on
5.3.0-rc.5, macOS). The concurrency rules in
[concurrency.md](concurrency.md) are unchanged — do not add main-thread
assumptions — but a slow query or slow login no longer freezes UI awaiting it.

## Classified authentication errors (CAP-04, CAP-16)

`auth.login(token:provider:)` failures now carry a classified reason:

```swift
do {
    _ = try await auth.login(token: token, provider: .development)
} catch let error as DittoError {
    if case .authenticationError(let reason) = error {
        switch reason {
        case .credentialsRejected(_, let clientInfoJSON):
            // The server refused the credentials. Obtain new ones; retrying unchanged fails again.
        case .retryableOrUnknown(_, let clientInfoJSON):
            // A transient or unknown failure; retrying may succeed.
        default: break
        }
    }
}
```

The associated `clientInfoJSON` is the raw webhook `clientInfo` JSON when the
server supplied one (a rejected-credentials response can embed, for example,
`{"reason":"expired"}`), and `nil` when absent — an unreachable login server
reports `.retryableOrUnknown` with no client info (executed on 5.3.0-rc.5
against a loopback mock that rejects credentials and an unreachable port).
Branch on the case, not on message text; see [errors.md](errors.md) for the
general hierarchy.

## Swift login deprecations

Both `login(token:provider:completion:)` overloads (the `String` and
`DittoAuthenticationProvider` provider forms) are deprecated in 5.3.0-rc.5. Use
`try await auth.login(token:provider:)` instead. The generic
`DittoError.AuthenticationErrorReason.failedToAuthenticate` case is deprecated too:
use `.credentialsRejected` for a permanent credential rejection and
`.retryableOrUnknown` for a transient or unclassified failure. Existing source still
compiles with deprecation warnings, but new RC code should use the async API and the
classified cases above (shipping-interface and release-note verified).

## Attachment error behavior (CAP-12, CAP-16)

On 5.3.0-rc.5, malformed token dictionaries passed to `fetchAttachment` or
`fetchAttachmentPublisher` report
`DittoError.storeError(.attachmentTokenInvalid(message:))` instead of crashing.
Continue to pass only SDK-produced tokens read from a document; this is misuse
protection, not a reason to persist or accept arbitrary token JSON. This behavior is
release-note/interface-verified, not exercised by the RC fixture. The release notes
also describe encrypted-attachment cleanup fixes; those were not executed.

## Related 5.3 changes owned elsewhere

- **DQL:** numerically equal integers and floats now group together in
  `GROUP BY` and count once in `DISTINCT`, and single-quoted string literals
  accept a doubled apostrophe (`'O''Reilly'`) with three legacy escape
  spellings deprecated — see the `write-dql` skill's 5.3 reference if
  installed, or <https://docs.ditto.live/dql/dql>.
- **Transports:** the 5.3 release notes list transport and radio improvements
  (including the combined inbound/outbound BLE connection budget). This skill
  cites them as release-note evidence only; no physical-radio behavior was
  executed for 5.3.0-rc.5. Radio strategy belongs to the `ditto-mesh-networking`
  skill.

## Evidence and limits for 5.3.0-rc.5

- **Executed** (macOS, Apple silicon, the fixture's `DITTO_53` suite): the full
  5.3.0-rc.5 leg — 114 tests plus the minimal app — passed. That includes
  subscription priorities (default `.normal`, all four priorities round-tripping
  through both argument overloads, `cancel()` removing the registration,
  close-and-replace changing priority), nonblocking `execute` and `login`
  yielding a `@MainActor` caller, and classified login failures
  (`.credentialsRejected` with client info and `.retryableOrUnknown` without,
  produced by a rejecting loopback mock and an unreachable loopback port — no
  real Portal login is involved).
- **Not executed:** the RC was compiled for every supported Apple platform —
  `build-platforms.sh 5.3.0-rc.5` succeeded for macOS (AppKit), the iOS Simulator,
  iOS device (code signing disabled) and Mac Catalyst on arm64 — but that is
  compile-only: no physical-device run, and radio behavior stays unexecuted. The
  starter CI matrix remains stable-only, although the generator accepts an explicit
  `major.minor.patch-rc.N` pin. The login classification evidence is fixture-produced
  against a mock, not a real credential round-trip. Deprecation and malformed-token
  behavior are release-note/shipping-interface evidence, not runtime probes. Anything
  here may change before 5.3.0 final.

Sources: the [5.3 Swift draft release
notes](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/release-notes-hub/swift), the
[5.3 RC subscription-priority
guide](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/subscription-priority) and
the published `DittoSwiftPackage` 5.3.0-rc.5 XCFramework's Swift interface.
