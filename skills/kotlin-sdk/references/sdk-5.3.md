# Kotlin SDK 5.3.0-rc.5 changes

5.3.0-rc.5 is a **release candidate**: anything here may change before 5.3.0
final. 5.2.0 remains the latest stable baseline this skill documents
([sdk-5.2.md](sdk-5.2.md)); for a new app resolve the latest stable release
from Maven Central. Cross-line tables and migration guidance stay in
[versions.md](versions.md).

## Contents

- [Subscription priorities (CAP-07, CAP-14)](#subscription-priorities-cap-07-cap-14)
- [Nonblocking suspend execution and login (CAP-04, CAP-08)](#nonblocking-suspend-execution-and-login-cap-04-cap-08)
- [Classified authentication errors (CAP-04, CAP-16)](#classified-authentication-errors-cap-04-cap-16)
- [Local attachment availability check (CAP-12)](#local-attachment-availability-check-cap-12)
- [Negative-integer CBOR behavior (CAP-08, CAP-19)](#negative-integer-cbor-behavior-cap-08-cap-19)
- [Related 5.3 changes owned elsewhere](#related-53-changes-owned-elsewhere)
- [Evidence and limits for 5.3.0-rc.5](#evidence-and-limits-for-530-rc5)

## Subscription priorities (CAP-07, CAP-14)

`registerSubscription` gained a trailing registration-options lambda; the
existing call shapes are unchanged, so existing code compiles:

```kotlin
val subscription = ditto.sync.registerSubscription(
    "SELECT * FROM cars WHERE mileage > :minimum",
    mapOf("minimum" to 100),
) {
    priority = DittoSyncSubscriptionPriority.High
}
subscription.priority   // High — reads the requested value back
```

- `DittoSyncSubscriptionPriority` has four values: `High`, `Normal`, `Low`
  and `Bulk`. Registering without options selects `Normal`, and
  `subscription.priority` reports `Normal`.
- **There is no priority mutation.** Changing priority means `close()` on the
  old registration and registering a replacement with the new priority; each
  handle still reports its own requested value (executed on 5.3.0-rc.5).
- Level semantics, duplicate-query resolution, receiver preference, monitoring and
  starvation caveats belong to the `sync-subscriptions` skill's
  [priority reference](../../sync-subscriptions/references/priority.md) when installed,
  or the [5.3 RC priority guide](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/subscription-priority).
  This file owns only the Kotlin call shape above.

## Nonblocking suspend execution and login (CAP-04, CAP-08)

On 5.2.0 and earlier, `store.execute` and `auth.login` were `suspend` but
blocked their calling thread while contending on the store lock or awaiting an
HTTP response. On 5.3.0-rc.5 both suspend without blocking: a coroutine
started `UNDISPATCHED` on `runBlocking`'s thread stayed incomplete (not
suspended-then-resumed on a blocked thread) while a write transaction held the
store lock and while `login` awaited a delayed HTTP response (executed on
5.3.0-rc.5, JVM). The concurrency rules in
[concurrency.md](concurrency.md) are unchanged — do not add main-thread
assumptions — but a slow query or slow login no longer freezes the calling
thread awaiting it.

## Classified authentication errors (CAP-04, CAP-16)

`DittoException.AuthenticationException` from `auth.login` now carries the
stable `AuthenticationFailureCode` categories introduced in 5.2.0, verified on
this line (executed on 5.3.0-rc.5):

```kotlin
try {
    auth.login(token, DittoAuthenticationProvider.development())
} catch (e: DittoException.AuthenticationException) {
    when (e.failureCode) {
        AuthenticationFailureCode.CredentialsRejected ->
            // The server refused the credentials. Obtain new ones; retrying unchanged fails again.
        AuthenticationFailureCode.RetryableOrUnknown ->
            // A transient or unknown failure; retrying may succeed.
        null -> Unit   // not from login — e.g. starting sync without a license
    }
    e.clientInfoJson    // raw webhook clientInfo JSON, or null when absent
}
```

- `CredentialsRejected` carries the webhook's `clientInfo` JSON (a rejecting
  server can embed, for example, `{"reason":"expired"}`) when supplied.
- `RetryableOrUnknown` is what an unreachable login server reports, with no
  client info.
- Non-login authentication failures (such as `sync.start()` without a valid
  activation) leave `failureCode` and `clientInfoJson` null — branch on the
  code, not on message text; see [errors.md](errors.md).

## Local attachment availability check (CAP-12)

The suspend `ditto.store.isAttachmentAvailableLocally(token)` call reports `true`
only when the attachment's complete bytes are already in local storage. It does not
start a download, report remote peer availability, or report progress. A `false` result
means the bytes are not fully local; use `fetchAttachment` if needed. Executed on
5.3.0-rc.5, JVM: after inserting an attachment, its query-result token reports `true`
and `attachmentFetchers` stays empty. Fetching behavior itself is unchanged
([attachments.md](attachments.md)).

## Negative-integer CBOR behavior (CAP-08, CAP-19)

The 5.3 draft release notes again call out correct CBOR encoding for negative integers
as an upgrade behavior to verify. The original off-by-one migration — including the
matching read-side bug, affected map-based arguments and the need to audit existing
data — is documented in [sdk-5.2.md](sdk-5.2.md). Upgrading does not repair documents
written with the old encoding.

The RC5 fixture re-runs that regression check for `-5` and `Int.MIN_VALUE`: map-based
arguments must match DQL numeric literals, and typed reads must preserve values seeded
by DQL literals. Comparing against literals avoids a symmetric encode/decode bug passing
a Kotlin-only round trip. Remove any app-side compensation only after auditing data
written by affected SDK versions.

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

- **Executed** (JVM, the fixture's 5.3 source set under
  `-PdittoVersion=5.3.0-rc.5`): the full 5.3.0-rc.5 leg — 24 tests plus the
  minimal app, which reports SDK version `5.3.0-rc.5` — passed. That includes
  subscription priorities (default `Normal`, all four priorities round-tripping
  through the options lambda, `close()` removing the registration,
  close-and-replace changing priority), nonblocking `execute` and `login`
  suspending without blocking the caller, classified login failures
  (`CredentialsRejected` with client info and `RetryableOrUnknown` without,
  produced by a rejecting loopback mock and an unreachable loopback port — no
  real Portal login is involved; non-login auth errors unclassified), local attachment availability without a fetch, and the
  negative-integer literal/binding regression checks for `-5` and `Int.MIN_VALUE`.
- **Source/artifact-verified:** RC5 public class files use Kotlin metadata 2.0.0 and
  the Android AAR declares `minCompileSdk=34`; the fixture still builds with its newer
  pinned toolchain, so Kotlin 2.0 and compileSdk 34 consumer builds were not executed.
- **Not executed:** no Android *device* run for the RC — the Android fixture's
  `assembleDebug` with `-PdittoLine=v5 -PdittoVersion=5.3.0-rc.5 -PdittoAbi=arm64-v8a`
  compiled successfully, but the RC was not installed or run on a device or emulator.
  The login classification evidence is fixture-produced against a mock, not a real
  credential round-trip. Anything here may change before 5.3.0 final.

Sources: the [5.3 Kotlin draft release
notes](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/release-notes-hub/kotlin), the
[5.3 RC subscription-priority
guide](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/subscription-priority) and
the published `com.ditto:ditto-kotlin` 5.3.0-rc.5 artifacts on Maven Central.
