# `tests/kotlin-sdk` — executable verification for `skills/kotlin-sdk`

Every claim in the Kotlin SDK skill marked **executed** was produced here. Two Gradle
projects cover the two version lines, because `live.ditto:ditto` (4.14.x) ships only an
Android AAR and `com.ditto:ditto-kotlin` (5.x) ships Android and JVM variants:

```
minimal-app/                       v5 on the JVM — 5.0.3, 5.1.0, 5.2.0 and 5.3.0-rc.5
  gradlew, gradle/wrapper/         Gradle 9.9.3 wrapper (committed)
  build.gradle.kts                 version from -PdittoVersion (default 5.2.0);
                                   host-detected ditto-binaries classifier; .env loading
  src/main/kotlin/MainV5.kt        the normative program in examples/minimal-app.md
  src/test/kotlin/DittoStoreTest.kt  JUnit 6: execute round-trip, observer delivery
                                   (runBlocking and runTest forms), flowOn probe
  src/test/kotlin/DataStreamsTest.kt two peers in one JVM over a TCP loopback listener:
                                   the Data Streams claims (10 tests)
  src/test52/kotlin/…SystemParametersTest.kt  5.2.0+ only: NGN via DittoConfig.systemParameters
  src/test52/kotlin/SDK52Test.kt    encryption, deletion, negative bindings, startup and metadata
  src/test53/kotlin/SDK53Test.kt    5.3.0-rc.5 only (compiled in by the version pin):
                                   subscription priorities, nonblocking execute/login,
                                   classified login failures, attachment availability
android-app/                       both lines on a device or emulator
  gradlew, gradle/wrapper/         Gradle 9.9.3 wrapper (committed)
  build.gradle.kts                 -PdittoLine=v4|v5 selects dependency, source set and
                                   compileSdk (35 / 36); AGP 9.5.3 built-in Kotlin
  src/v4/kotlin/.../MainActivity.kt   4.14.7 flow, v4 API shape
  src/v5/kotlin/.../MainActivity.kt   5.x flow plus the on-device thread probes
```

## Prerequisites

- JDK 17. The committed wrapper downloads Gradle 9.9.3 (AGP 9.5.3 needs ≥ 9.6).
- `DITTO_OFFLINE_LICENSE` in the environment or in the gitignored repo-root `.env`
  (copy `.env-sample`). Environment variables take precedence over `.env`, matching
  `tests/lib/load-env.mjs`. Everything here runs offline-only. If the license is bound
  to a database ID, set `DITTO_DATABASE_ID` too; both projects pass it through.
- JVM leg: Apple silicon macOS, Linux x64/arm64 or Windows x64. Ditto publishes no
  `macos-x64` binaries, so an Intel Mac cannot run the JVM leg.
- Android leg: Android SDK (`ANDROID_HOME`) with platform 36 installed, `adb` on
  `PATH`, and a connected device or booted emulator.

## Security dependency pins

The fixtures select KGP 2.5.0 (including AGP's buildscript classpath), align v5 Java
OpenTelemetry modules through BOM 1.68.0, and align v4 Android Jackson modules through
BOM 2.18.12. Jackson 2.22.4 fails Android dexing at this fixture's `minSdk` 24:
its Kotlin module uses `MethodHandle.invokeExact`, which requires API 26. Keep
the patched 2.18 line; Dependabot may update its patches, but minor/major upgrades
require a separate compatibility review.

Coroutines core, Android and test modules use 1.11.0; JUnit Jupiter and
its explicit platform launcher resolve together to 6.1.3. AGP build-time transitives
also receive explicit mature security fixes.
Both wrapper JARs match Gradle's published 9.9.3 checksum, and distribution downloads
verify `distributionSha256Sum`. See `scripts/check-dependency-age.py` and
`scripts/dependency-inventory.gradle` for repeatable age and OSV checks.

## CI credentials

Configure `DITTO_OFFLINE_LICENSE` in both the repository's **Actions secrets** and
**Dependabot secrets**. GitHub uses the latter for Dependabot-triggered workflows;
an Actions secret alone leaves the license empty in dependency PRs. The workflow
checks this before running Gradle and fails explicitly if the secret is missing.
See [GitHub's Dependabot troubleshooting guidance](https://docs.github.com/en/code-security/reference/supply-chain-security/troubleshoot-dependabot/dependabot-on-actions).

Gradle version updates are grouped across both fixture directories so related
runtime and test dependencies can be reviewed and validated in one PR. The
three-day cooldown and separate security-update group remain enabled.
CI also assembles Android debug APKs against 4.14.7, 5.0.3, 5.1.0, 5.2.0 and
5.3.0-rc.5, without a license or emulator, to catch dexing failures that dependency
resolution alone cannot detect. Device execution remains a separate manual check.

## Running the JVM leg (v5)

```bash
cd tests/kotlin-sdk/minimal-app
./gradlew run  -PdittoVersion=5.2.0 --console=plain -q    # prints the transcript in examples/minimal-app.md
./gradlew test -PdittoVersion=5.2.0                       # 19 tests (14 below 5.2.0)
./gradlew run  -PdittoVersion=5.1.0 --console=plain -q
./gradlew test -PdittoVersion=5.1.0
./gradlew run  -PdittoVersion=5.0.3 --console=plain -q
./gradlew test -PdittoVersion=5.0.3
./gradlew run  -PdittoVersion=5.3.0-rc.5 --console=plain -q   # release candidate; SDK version: 5.3.0-rc.5
./gradlew test -PdittoVersion=5.3.0-rc.5                      # 24 tests: adds the SDK53 source set
```

Expected `run` output (the observer fires once with the empty store, then with the write):

```
observer: 0 car(s)
observer: 1 car(s)
read-back make: Toyota
SDK version: 5.2.0
```

The program between the `snippet:start kotlin-minimal-app` and `snippet:end` markers in
`MainV5.kt` is copied into the `## Program` block of
`skills/kotlin-sdk/examples/minimal-app.md` by `python3 scripts/sync-snippets.py`. The
marked parts of `build.gradle.kts`, `settings.gradle.kts`, the Android build files, and
`DittoStoreTest.kt` are copied into the skill's `references/` the same way. Edit the
source here, then run the script; CI fails when a copy drifts. Code outside the markers
(the `.env` fallback, test logging, per-line source sets) is CI-only.

| Test | Claim it backs |
|---|---|
| `insertThenReadBack` | `execute` round-trip and typed accessors (`references/store.md`) |
| `observerReportsTheWrite` | observer delivery under `runBlocking`; `@TempDir` isolation (`references/testing.md`) |
| `observerReportsTheWriteUnderRunTest` | the `runTest` + `withContext(Dispatchers.Default)` alternative (`references/testing.md`) |
| `flowOnDoesNotReachTheObserveTransform` | `.flowOn()` does not move the `observe()` transform (`references/concurrency.md`) |
| `DataStreamsTest` (10) | Data Streams: round-trip both ways, `sendAndForget`, monitoring send, `closeSync`/`waitUntilClosed`, reliability mismatch, invalid topics, one acceptor per topic, candidate ownership with `take()`, acceptor close vs open streams, arguments, `maxSendSize` (`references/data-streams.md`, `skills/data-streams`) |
| `DataStreamsSystemParametersTest` (5.2.0+) | NGN enabled through `DittoConfig.systemParameters` instead of the environment |
| `SDK52Test` (4, 5.2.0+) | Negative integer bindings agree with DQL literals; encrypted reopen and deletion; invalid startup settings; string-only attachment metadata |
| `SDK53Test` (5, 5.3.0-rc.5 only) | Subscription priorities (default `Normal`, all four values, close-and-replace); nonblocking suspend `execute`/`login`; classified `CredentialsRejected`/`RetryableOrUnknown` login failures and unclassified non-login auth errors; local attachment availability without a fetch (`skills/kotlin-sdk/references/sdk-5.3.md`) |

The Data Streams tests run two Ditto instances in the test JVM: one listens on a TCP
loopback port, the other dials it, LAN discovery is off, and the Gradle test task sets
`DITTO_NETWORK_ENABLE_NGN=true` / `DITTO_REPLICATION_OVER_NGN=false` because the native
core reads NGN from the process environment at start-up. They print the SDK's exact error
strings and two observed JVM defects (`arguments()` throwing when none were sent;
`topic()` returning garbage); see `skills/kotlin-sdk/references/data-streams.md`.

## Running the Android leg (v4 and v5)

```bash
cd tests/kotlin-sdk/android-app
./gradlew installDebug -PdittoLine=v5 -PdittoVersion=5.2.0 -PdittoAbi=arm64-v8a
./gradlew installDebug -PdittoLine=v5 -PdittoVersion=5.1.0 -PdittoAbi=arm64-v8a
./gradlew installDebug -PdittoLine=v5 -PdittoVersion=5.0.3 -PdittoAbi=arm64-v8a
./gradlew installDebug -PdittoLine=v4 -PdittoVersion=4.14.7 -PdittoAbi=arm64-v8a
./gradlew assembleDebug -PdittoLine=v5 -PdittoVersion=5.3.0-rc.5 -PdittoAbi=arm64-v8a  # RC compile-only check
# after each install:
adb shell am start -n live.ditto.minimal/.MainActivity
adb logcat -d | grep DittoMinimal
```

`-PdittoAbi` is optional and keeps only that ABI: the SDK bundles four, which makes the
debug APK ~220 MB and can exhaust a small emulator image. Use `-PdittoLicense=…` to
override the license for one build. With several devices attached, install the APK from
`build/outputs/apk/debug/` with `adb -s <serial> install -r`.

Expected logcat, v5 (the two bracketed probes are what the JVM cannot answer for Android):

```
observer: 0 car(s) [thread=main main=true]
observe() transform under flowOn(IO) ran on thread=main
observer: 1 car(s) [thread=main main=true]
read-back make: Toyota
SDK version: 5.2.0
EXIT=0
```

Expected logcat, v4: `observer: 0 car(s)`, `observer: 1 car(s)`, `read-back make: Toyota`,
`SDK version: AndJ4.14.7_7506fa2fd0`, `EXIT=0`.

Recorded runs: Pixel 10a (Android 17) for 5.2.0, 5.1.0, 5.0.3 and 4.14.7; emulator API 35 for
4.14.7. A `compileSdk` 35 build of the 5.0.x–5.2.x leg fails `CheckAarMetadata` — those
AARs enforce 36. The 5.3.0-rc.5 AAR declares 34, but this fixture keeps 36 and its RC leg
was assembled only, not installed or run.

## CI

`.github/workflows/kotlin-skill-tests.yml` runs the JVM leg on `ubuntu-latest` for
5.0.3, 5.1.0, 5.2.0 and 5.3.0-rc.5 (the RC adds the `SDK53Test` source set; its
run locally passed 24 tests plus the minimal app) whenever
`skills/kotlin-sdk/**`, `tests/kotlin-sdk/**` or the workflow changes, using the
`DITTO_OFFLINE_LICENSE` repository secret. The Android leg assembles debug APKs
in CI for those same versions — the 5.3.0-rc.5 `assembleDebug`
(`-PdittoLine=v5 -PdittoAbi=arm64-v8a`) also passed locally, compile-only — and
device execution is manual; its transcripts are recorded in
`skills/kotlin-sdk/examples/minimal-app.md`.
