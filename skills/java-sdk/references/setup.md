# Setup — Ditto Java Server SDK

## Contents

- [CAP-01 Prerequisites and install](#cap-01-prerequisites-and-install)
  - [Requirements](#requirements)
  - [Gradle](#gradle)
  - [Maven](#maven)
  - [Native binaries: one jar per platform](#native-binaries-one-jar-per-platform)
  - [Spring Boot fat jars](#spring-boot-fat-jars)
- [CAP-02 Permissions and platform configuration](#cap-02-permissions-and-platform-configuration)
  - [Persistence directory and file system](#persistence-directory-and-file-system)
  - [Bluetooth LE](#bluetooth-le)
  - [LAN, TCP and WebSocket](#lan-tcp-and-websocket)
  - [Logging noise on stdout](#logging-noise-on-stdout)

> **Sources for this file.** <https://docs.ditto.live/sdk/latest/install-guides/java/server>,
> <https://docs.ditto.live/sdk/latest/compatibility/java>,
> <https://docs.ditto.live/sdk/latest/deployment/bluetooth-on-linux>, the Gradle module
> metadata published with `com.ditto:ditto-binaries` on Maven Central (5.0.4 – 5.4.0-preview.1),
> and the builds described under each heading, executed on macOS arm64 with JDK 17.

Everything here is the **5.x Java Server SDK** (`com.ditto:ditto-java`, package
`com.ditto.java`). There is no 4.x Java Server artifact; per-version differences live in
[versions.md](versions.md). Android is **not** a target of this SDK in v5 — use the Kotlin
SDK there (<https://docs.ditto.live/sdk/latest/compatibility/java>).

## CAP-01 Prerequisites and install

### Requirements

| | |
|---|---|
| JDK | 17 or later (compile and run). |
| OS / arch | Windows 10+ x86_64; Linux x86_64 and aarch64 (Ubuntu 20.04+); macOS 12+ on arm64 (Apple Silicon). **No macOS x86_64.** |
| Artifacts | `com.ditto:ditto-java` (API) **and** `com.ditto:ditto-binaries` (native core), same version. |
| Repository | Maven Central. |

Pin one version and use it for both artifacts. For a new project resolve the latest stable
release on Maven Central (`5.3.1` is the latest verified stable release; 5.4 preview features
were verified on `5.4.0-preview.1` — `5.4.0` GA is not yet released).

### Gradle

`ditto-java` goes on `implementation`; `ditto-binaries` is only needed at run time, so
`runtimeOnly` keeps the native jar off the compile classpath:

```kotlin
// build.gradle.kts
// Resolve the latest stable release from Maven Central (use "5.4.0-preview.1" for 5.4 preview features).
val dittoVersion = "5.3.1"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(17) }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("com.ditto:ditto-java:$dittoVersion")

    // Either: every platform in one jar (simplest; ~80–130 MB download depending on version) ...
    runtimeOnly("com.ditto:ditto-binaries:$dittoVersion")

    // ... or only the platform(s) you deploy to (~22–28 MB each). Repeat the block per platform.
    // runtimeOnly("com.ditto:ditto-binaries:$dittoVersion") {
    //     capabilities { requireCapability("com.ditto:ditto-binaries-linux-x64") }
    // }
}
```

The complete Spring Boot build used by this skill's example app is in
[../examples/minimal-app.md](../examples/minimal-app.md).

### Maven

Maven does not read Gradle capabilities; pick a platform with the classifier of the same
name. Omit `<classifier>` to get the all-platform jar.

```xml
<properties>
  <maven.compiler.release>17</maven.compiler.release>
  <!-- Resolve the latest stable release from Maven Central (or 5.4.0-preview.1 for 5.4 preview). -->
  <ditto.version>5.3.1</ditto.version>
</properties>

<dependencies>
  <dependency>
    <groupId>com.ditto</groupId>
    <artifactId>ditto-java</artifactId>
    <version>${ditto.version}</version>
  </dependency>
  <dependency>
    <groupId>com.ditto</groupId>
    <artifactId>ditto-binaries</artifactId>
    <version>${ditto.version}</version>
    <classifier>linux-x64</classifier> <!-- or macos-arm64, linux-arm64, windows-x64 -->
    <scope>runtime</scope>
  </dependency>
</dependencies>
```

Executed (Maven 3.9.9, 5.4.0-preview.1): with `<classifier>macos-arm64</classifier>` the
classpath held `ditto-binaries-5.4.0-preview.1-macos-arm64.jar` and `DittoFactory.create`
opened a store; without a classifier it resolved the all-platform
`ditto-binaries-5.4.0-preview.1.jar`. The install guide shows Gradle only.

### Native binaries: one jar per platform

| Gradle capability (`com.ditto:` prefix) / Maven classifier | Platform | Versions |
|---|---|---|
| `ditto-binaries-macos-arm64` / `macos-arm64` | macOS Apple Silicon | 5.0.0+ |
| `ditto-binaries-linux-x64` / `linux-x64` | Linux x86_64 (glibc) | 5.0.0+ |
| `ditto-binaries-linux-arm64` / `linux-arm64` | Linux aarch64 | 5.0.0+ |
| `ditto-binaries-windows-x64` / `windows-x64` | Windows x86_64 | 5.0.0+ |
| `ditto-binaries-linux-musl-x64` / `linux-musl-x64` | Linux x86_64 musl (Alpine) | **5.4.0-preview.1**; on 5.3 only in the separate `5.3.0-experimental-musl.1` release. Check that it resolves for your version |

The install guide lists only `windows-x64`, `linux-x64` and `macos-arm64`; `linux-arm64` is
published in the Gradle module metadata of every 5.x release (checked 5.0.4, 5.1.1, 5.2.0,
5.3.1, 5.4.0-preview.1). Executed: requiring two capabilities (macOS + Linux, two
`runtimeOnly` blocks) puts both classifier jars on the classpath and works.

**Symptom when the binaries are missing or for the wrong platform** (executed,
5.4.0-preview.1 with only `linux-x64` on a Mac): `Ditto.VERSION` still works, but the first
`DittoFactory.create` throws an **`ExceptionInInitializerError`** (an `Error`, not a
`DittoException`) caused by:

```text
java.lang.IllegalStateException: Unable to find binary 'libdittoall.dylib' for Darwin ARM64 on classpath at 'macos/arm64/libdittoall.dylib'!
Make sure you've included a `ditto-binaries` dependency for the correct platform.
```

Build a per-platform artifact on (or for) the platform it will run on; CI on Linux with a
`macos-arm64`-only build fails the same way.

### Spring Boot fat jars

Executed (Spring Boot 4.2.1, 5.4.0-preview.1): `bootJar` nests `ditto-binaries` under
`BOOT-INF/lib/` and `java -jar` loads the natives straight from the nested jar
(`Loading native library at path: jar:nested:…/BOOT-INF/lib/ditto-binaries-5.4.0-preview.1.jar!/macos/arm64/libdittoall.dylib`)
— no unpacking step is needed. The jar was 162 MB with the all-platform binaries; use a
capability to ship one platform. Bean wiring and shutdown are in
[spring-boot.md](spring-boot.md).

Nothing has to be called before the first Ditto API call: the natives load on first use of
`DittoFactory`.

## CAP-02 Permissions and platform configuration

**Support: partial** — a server JVM has no manifest, entitlement or runtime-permission API;
Ditto exposes nothing to request OS permissions. What remains is OS-level setup below.
Targets: `all`.

### Persistence directory and file system

- Pass an **absolute** `persistenceDirectory`. The two overloads treat a relative path
  differently (executed on 5.0.4 and 5.4.0-preview.1): `persistenceDirectory(String)`
  resolves it under Ditto's per-OS default root (macOS: `relative-dir` became
  `~/Library/Application Support/ditto/relative-dir`), while `persistenceDirectory(File)`
  calls `getAbsolutePath()` and so resolves against the JVM working directory. Default roots
  (source: `sdks/kotlin/ditto-internal/src/jvmMain/kotlin/com/ditto/internal/util/PlatformDependentDittoImplementation.jvm.kt:45`
  at commit `34241c65a8e`, unchanged since `sdk-release-5.0.4`):

  | OS | Default root |
  |---|---|
  | macOS | `~/Library/Application Support/ditto` |
  | Linux | `$XDG_DATA_HOME/ditto`, else `~/.local/share/ditto` |
  | Windows (user) | `%LOCALAPPDATA%\ditto`, else `%APPDATA%\ditto`, else `~\AppData\Local\ditto` |
  | Windows (service: `USERNAME` is `SYSTEM` or ends in `$`) | `%ProgramData%\ditto` |

- In a container, point it at a mounted volume; the process needs read/write/lock access.
  Only one `Ditto` instance may hold a directory at a time — see
  [connect.md](connect.md#persistence-directory).
- Don't put it under a JUnit `@TempDir` that is deleted while the instance is still open
  (see [testing.md](testing.md)).

### Bluetooth LE

- **Linux:** BlueZ **5.66+** is required (Ubuntu 22.04 and earlier ship older BlueZ). For
  iOS peers, disable the BlueZ battery plugin and set `ControllerMode = le`; for multiple
  advertisements grant `cap_net_raw,cap_net_admin` — steps and commands in
  <https://docs.ditto.live/sdk/latest/deployment/bluetooth-on-linux>. Watch the `BLUETOOTH`
  source in the transport-condition callback to see whether it came up
  ([transports.md](transports.md#transport-conditions)).
- **macOS:** the OS asks the user to allow Bluetooth for the app that launched the JVM
  (inference from macOS privacy rules; not exercised headless). Executed on a Mac with
  Bluetooth already allowed: the `BLUETOOTH` condition reported `OK` on sync start.
- **Servers without a radio:** turn BLE off in the transport config rather than leaving it
  failing ([transports.md](transports.md#update-in-place-updatetransportconfig)).
- Wi-Fi Aware is not supported on any Java SDK platform (compatibility table), even though
  the JVM default config has `wifiAware` enabled — see the multicast caveat in
  [transports.md](transports.md#reliable-udp-multicast-540). The table lists AWDL for macOS,
  but the Java transport config has no AWDL switch.

### LAN, TCP and WebSocket

- LAN discovery uses mDNS and multicast; firewalls must allow them, and the TCP/HTTP listen
  ports you configure must be open inbound. Container bridge networks usually block mDNS —
  use explicit `connect` addresses ([transports.md](transports.md#connecting-to-known-peers)).
- Network topology guidance is the `ditto-mesh-networking` skill's subject, and
  <https://docs.ditto.live/sdk/latest/deployment/network-deployment>.

### Logging noise on stdout

Every JVM start prints three `Loading native library at path: …` lines to stdout (executed;
independent of `DittoLogger` settings), and the core logs at INFO by default. Route and
filter logs as described in [observability.md](observability.md).
