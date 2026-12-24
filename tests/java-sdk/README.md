# tests/java-sdk — executable evidence for the `java-sdk` skill

## Contents

- [Layout](#layout)
- [Running](#running)
- [What each suite proves](#what-each-suite-proves)
- [Editing published code](#editing-published-code)
- [Prerequisites and pitfalls](#prerequisites-and-pitfalls)

Every ```java block the skill publishes is generated from files here by
`scripts/sync-snippets.py`, and `scripts/verify-snippets.py` fails if a hand-written
```java fence appears in the skill or a `java-*` region goes unused. Behavioural claims
the skill marks *executed* are assertions (or printed `probe:` observations) in these
tests, with these exceptions, which were **one-off local runs** on macOS arm64 and are
not repeated by the fixture or CI: the Maven classifier build, the missing
`ditto-binaries` `ExceptionInInitializerError`, `bootJar` started with `java -jar`, the
two-capability classpath, the macOS Bluetooth transport condition, the conflicting TCP
listener port-in-use probe (`transports.md`), the multi-peer `system:data_sync_info`
observer burst (`sync.md`), and the pre-start vs post-start default `deviceName` check
(`presence.md`).

## Layout

```
tests/java-sdk/
├── minimal-app/                    # one Gradle project; -PdittoVersion selects the SDK
│   ├── build.gradle.kts            # Spring Boot 4.2 + com.ditto:ditto-java (snippet java-build)
│   ├── src/main/java/com/example/cars/   # examples/minimal-app.md (whole files)
│   ├── src/main/resources/application.properties
│   ├── src/test/java/
│   │   ├── com/example/cars/CarsApplicationTest.java  # the app over real HTTP
│   │   ├── probes/                 # behavior probes valid on every 5.x line
│   │   └── samples/                # reference snippets valid on every 5.x line
│   ├── src/test52/java/            # compiled only when dittoVersion >= 5.2
│   ├── src/test53/java/            # … >= 5.3 (subscription priority, local attachment check)
│   └── src/test54/java/            # … >= 5.4 (Data Streams, encryption, deleteStore, multicast)
└── scripts/verify-snippets.py      # every ```java block is generated; every region used
```

## Running

```bash
cd tests/java-sdk/minimal-app
./gradlew test                                   # baseline: 5.4.0-preview.1
./gradlew test -PdittoVersion=5.3.1              # any other published version
./gradlew bootRun                                # the service on :8080
python3 ../scripts/verify-snippets.py
```

`DITTO_OFFLINE_LICENSE` (required) and `DITTO_DATABASE_ID` (optional) come from the
environment or the repo-root `.env`; the environment wins. Java compiles with
`-Xlint:all -Werror`, so a deprecated API in a sample fails the build.

CI: `.github/workflows/java-skill-tests.yml` is configured to run 5.0.4, 5.1.1, 5.2.0,
5.3.1 and 5.4.0-preview.1 on Ubuntu (Temurin 17), fail on any failed test, and grep the
Spring transcript lines. The recorded results are local runs of the same versions on
macOS arm64 (OpenJDK 17.0.21, Gradle 9.9.3). `DITTO_URL`/`DITTO_TOKEN` (optional)
enable the Ditto Server login sample; CI leaves them unset, so it is skipped there.

## What each suite proves

- **CarsApplicationTest** — the published Spring Boot program starts, `POST /cars`
  returns 201, the observer snapshot and `GET /cars/{id}` return the document, an unknown
  id is 404, and `Ditto.VERSION` equals the requested version.
- **probes/StoreTest** — `CompletionStage` failure surfacing (stage, not call), result
  and item closing after the handler, `executeRaw` ownership, strict CBOR accessors,
  conflict policies, transactions (commit, rollback, read-only, failing statement),
  indexes, `EVICT`, attachments.
- **probes/ObserverTest** — listener threads, the initial callback, serialization and
  coalescing, `signalNext`, diffs, `Flow.Publisher`, a throwing listener closing the
  observer, dropped handles not being collected, non-`SELECT` observers.
- **probes/LifecycleTest** — activation errors, persistence-directory resolution, store
  locking, `close()` idempotence and use-after-close errors, presence and logging.
- **test52/test53/test54 probes** — `systemParameters`, subscription priority,
  `isAttachmentAvailableLocally`, encryption-key errors, `deleteStore`, multicast
  defaults, and the two-peer Data Streams lifecycle over TCP loopback.
- **samples/** — the reference snippets, each run, not just compiled.

## Editing published code

Edit the Java here, never the generated Markdown. Mark a region with
`// snippet:start java-<topic>-<name>` / `// snippet:end …` (regions must not nest),
reference it from the skill with `<!-- snippet: java-<topic>-<name> -->` /
`<!-- /snippet -->`, then run `python3 scripts/sync-snippets.py` from the repo root.
Put API that exists only on newer lines under `src/test5N/java` so older versions still
compile.

## Prerequisites and pitfalls

- JDK 17+. The plain `ditto-binaries` coordinate is an 80–130 MB jar (by version) with every platform's
  native library; the first resolution of each version is slow.
- Use per-test directories under `build/`, not JUnit `@TempDir`: Spring caches the
  application context (and its open `Ditto`) across test classes, so a deleted temp dir
  fails with `sqlite: file unlinked while open`.
- One `Ditto` per directory per process: a second `DittoFactory.create` on an open
  directory fails `File already locked`.
- The Ditto core logs at `INFO` to stdout by default; the probes lower it to `WARNING`.
