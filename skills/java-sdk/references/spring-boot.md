# Spring Boot integration — Ditto Java Server SDK

How to host one `Ditto` instance inside a Spring Boot service. The complete, executed
program is [the minimal app](../examples/minimal-app.md); this file explains the choices
in it and the traps around them. Everything here was executed with Spring Boot 4.2.1 on
Ditto 5.0.4–5.4.0-preview.1 unless tagged.

> **Sources for this file.** Executed `@SpringBootTest` and context-shutdown tests;
> `com.ditto.java` sources at 5.4.0-preview.1 (`Ditto`, `DittoLogger`); Spring Framework
> bean-lifecycle documentation
> (<https://docs.spring.io/spring-framework/reference/core/beans/factory-nature.html>);
> <https://docs.ditto.live/sdk/latest/quickstarts/java-server>.

## Contents

- [Dependencies and the Kotlin runtime](#dependencies-and-the-kotlin-runtime)
- [One `Ditto` bean, closed by the container](#one-ditto-bean-closed-by-the-container)
- [Components that own subscriptions and observers](#components-that-own-subscriptions-and-observers)
- [Controllers: return the `CompletionStage`](#controllers-return-the-completionstage)
- [Streaming changes to clients (SSE)](#streaming-changes-to-clients-sse)
- [Configuration and secrets](#configuration-and-secrets)
- [Logging](#logging)
- [Tests](#tests)
- [Packaging](#packaging)

## Dependencies and the Kotlin runtime

`build.gradle.kts` in [the minimal app](../examples/minimal-app.md#build-files) is the
reference: `spring-boot-starter-web`, `com.ditto:ditto-java`, and
`runtimeOnly("com.ditto:ditto-binaries")` at the same version. Install detail and
per-platform binaries: [setup.md](setup.md).

The Ditto Java SDK is implemented on Kotlin and depends on `kotlin-stdlib` and
`kotlinx-coroutines`. Spring Boot's dependency management **upgrades** them (Boot 4.2.1:
`kotlin-stdlib` 2.1.21 → 2.4.21, `kotlinx-coroutines` 1.10.2 → 1.11.0). Every Ditto
line in this skill ran its full suite under those upgrades without a failure. If a future
Boot release causes a `NoSuchMethodError` inside `com.ditto.internal`, pin the Kotlin
versions back with `extra["kotlin.version"]` / `extra["kotlin-coroutines.version"]`
rather than excluding the dependencies.

## One `Ditto` bean, closed by the container

```text
@Bean(destroyMethod = "close") Ditto ditto(...)   // DittoConfiguration in the minimal app
```

- **One instance per process and directory.** A singleton bean is the natural owner;
  a second instance on the same directory fails `File already locked`.
- **Name `destroyMethod = "close"`.** Spring's default inference for `@Bean` methods
  finds a public `close()`, but `Ditto` is not `AutoCloseable` and inference does not
  apply to other registration styles (a `@Component` wrapper, a `BeanDefinition`);
  stating it keeps the shutdown contract visible.
- **Close on a failed factory method.** If `setOfflineOnlyLicenseToken` or
  `getSync().start()` throws, Spring never destroys the bean — the minimal app closes the
  instance itself before rethrowing, otherwise the directory stays locked for a retry.
- **Shutdown order.** Spring destroys a bean's dependents before the bean. A repository
  that injects `Ditto` therefore runs its `@PreDestroy` (closing its observer and
  subscription) before `Ditto.close()`. Executed: after `context.close()` both handles
  report `isClosed()`, `execute` on the instance fails, and a new context opens the same
  directory.
- **Directory.** The minimal app passes `new File(persistenceDirectory).getAbsoluteFile()`,
  so a relative property value resolves against the working directory (the `File`
  overload does that anyway). Passing the property as a `String` would instead put a
  relative value under the OS application-data root. In production set an absolute path
  ([connect.md](connect.md)).

Don't call `ditto.getSync().start()` from a `@PostConstruct` on another bean, or start
Ditto lazily on the first request: a peer that should be syncing should start with the
service. For Ditto Cloud (`Connect.Server`) set the expiration handler before
`getSync().start()` — [connect.md](connect.md).

## Components that own subscriptions and observers

`CarRepository` in the minimal app is the pattern:

- register the subscription and observer in the constructor, hold both in `final`
  fields, close them in `@PreDestroy`;
- the observer listener copies each result into immutable records and publishes them
  through a `volatile` field — request threads read the snapshot without touching Ditto;
- the listener catches decoding failures per item, because an exception escaping the
  listener closes the observer ([anti-patterns.md](anti-patterns.md));
- the listener runs on a Ditto worker thread (`…InternalDittoStore#N` in the Spring log),
  never on a Tomcat thread, and one at a time per observer.

Request-scoped observers (one per HTTP request or WebSocket session) must be closed when
the request or session ends; prefer one long-lived observer and fan out from its
snapshot. For streaming to clients, `observe(...)` returns a JDK `Flow.Publisher`
([observers.md](observers.md)).

## Controllers: return the `CompletionStage`

Spring MVC accepts `CompletionStage<T>` return values and completes the response when
the stage does, releasing the servlet thread meanwhile. `CarController` returns the
stage from `repository.upsert(...)` mapped to `ResponseEntity.status(201)`. A failed
stage goes through Spring's exception resolution; the `DittoException` may arrive
wrapped in a `CompletionException` once you compose stages, so unwrap the cause in a
`@ControllerAdvice` before mapping it — [errors.md](errors.md).

Avoid `.join()` in controllers: it holds a servlet thread for the round trip and turns
every store error into an unchecked `CompletionException` with a generic 500.

## Streaming changes to clients (SSE)

For push updates, register one observer per client and tie its lifetime to the
`SseEmitter`. The listener runs on a Ditto thread and must not block, so it copies the
values out and hands the network write to an executor; a failed send completes the
emitter with the error, and the emitter's completion, timeout and error callbacks close
the observer:

<!-- snippet: java-spring-sse -->
<!-- Generated by scripts/sync-snippets.py from code CI runs. Edit the marked source, not this block. -->
```java
@RestController
class CarStreamController {
    private final Ditto ditto;
    private final ExecutorService sender = Executors.newFixedThreadPool(4);

    CarStreamController(Ditto ditto) {
        this.ditto = ditto;
    }

    @GetMapping(path = "/cars/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream() throws DittoException {
        SseEmitter emitter = new SseEmitter(0L); // no timeout; the client disconnect ends it
        DittoStoreObserver observer = ditto.getStore().registerObserver(
            "SELECT * FROM cars ORDER BY _id",
            (DittoQueryResult result, DittoSignalNext signalNext) -> {
                List<String> cars = new ArrayList<>(); // copy out: the result is closed after return
                for (DittoQueryResultItem item : result.getItems()) cars.add(item.getJsonString());
                String payload = "[" + String.join(",", cars) + "]";
                try {
                    sender.execute(() -> {             // never block the Ditto thread on network I/O
                        try {
                            emitter.send(SseEmitter.event().name("cars").data(payload));
                            signalNext.signal();       // serialize sends per emitter; coalesce rapid writes
                        } catch (IOException | RuntimeException e) {
                            emitter.completeWithError(e); // client gone: triggers the cleanup below
                        }
                    });
                } catch (RejectedExecutionException shutdown) {
                    emitter.completeWithError(shutdown);
                }
            });
        Runnable cleanup = () -> {
            try {
                observer.close();                      // one observer per client: always close it
            } catch (DittoException ignored) {
                // already closed
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
        return emitter;
    }

    @PreDestroy
    void stop() {
        sender.shutdownNow();
    }
}
```
<!-- /snippet -->

Executed (5.0.4 and 5.4.0-preview.1): the client received the current result and then an
inserted car as `data:` JSON-array events; after the client disconnected, the next change
made `send` fail and the store's observer count dropped by one. In that run the disconnect
was noticed only on a later send, so expect an idle stream to keep its observer until
something changes; a periodic heartbeat event would surface it sooner (not executed).

## Configuration and secrets

`application.properties` in the minimal app maps environment variables to properties:

```properties
ditto.database-id=${DITTO_DATABASE_ID:java-minimal-app}
ditto.offline-license=${DITTO_OFFLINE_LICENSE:}
```

Keep the license and any cloud token in the environment or a secret store, never in the
committed file. A bad token fails at startup with `ActivationException: The license failed
verification`. A database ID mismatch need not: the offline license used for this skill's tests was accepted with a different, random
database ID (activation and `getSync().start()` succeeded; executed on 5.0.4 and
5.4.0-preview.1), so a mismatch is not guaranteed to fail at startup. Peers only sync
with peers that use the same database ID, so set the ID your other peers use.

Ditto reads environment variables named `DITTO_<NAME>` as system-parameter overrides.
Variables that are not system parameters — `DITTO_OFFLINE_LICENSE`, `DITTO_DATABASE_ID`
— each produce a harmless startup warning (executed, 5.4.0-preview.1): `The Ditto
environment variable offline_license is set, but it is not a known system parameter …`.
Use a different prefix (for example `APP_DITTO_LICENSE`) if the warnings matter.

## Logging

The Ditto core logs at `INFO` to standard output by default, separately from Logback.
Route it into SLF4J once, before the first `DittoFactory.create` — at the top of
`main`, before `SpringApplication.run`:

<!-- snippet: java-spring-log-bridge -->
<!-- Generated by scripts/sync-snippets.py from code CI runs. Edit the marked source, not this block. -->
```java
/**
 * Call before DittoFactory.create, e.g. from main() before SpringApplication.run.
 * On 5.0.x a callback set before the first create is dropped: call it again after.
 */
static void routeDittoLogsToSlf4j() {
    Logger log = LoggerFactory.getLogger("ditto");
    DittoLogger.setMinimumLogLevel(DittoLogLevel.INFO);
    DittoLogger.setCustomLogCallback((level, message) -> {
        switch (level) {
            case ERROR -> log.error(message);
            case WARNING -> log.warn(message);
            case INFO -> log.info(message);
            case DEBUG, VERBOSE -> log.debug(message);
        }
    });
}
```
<!-- /snippet -->

On **5.0.x** a callback installed before the first `DittoFactory.create` is silently
dropped (executed: 0 lines in a fresh JVM); call `routeDittoLogsToSlf4j()` again right
after `create` (in the `Ditto` bean method). From 5.1 the early call works and also
captures startup lines (executed on 5.1.1–5.4.0-preview.1). With the callback installed,
the core's log lines arrive through it. Output emitted before or outside the core logger still goes to stdout:
`Loading native library at path: …` lines, tracing initialization, and the environment
warnings above. Log level and file export: [observability.md](observability.md).

## Tests

- `@SpringBootTest(webEnvironment = RANDOM_PORT)` with a real Ditto instance works; the
  minimal app's test drives the service over HTTP.
- Give each context its own directory with `@DynamicPropertySource`, under `build/` —
  **not** JUnit `@TempDir`: Spring caches the application context (and its open `Ditto`)
  across test classes, so JUnit deletes the temp directory while Ditto still has it open
  (`sqlite: file unlinked while open`).
- Two test classes with different context configurations open two contexts, and so two
  `Ditto` instances; give them different directories.
- More: [testing.md](testing.md).

## Packaging

`./gradlew bootJar` produces a runnable jar that contains `ditto-binaries`; the SDK
extracts its native library at startup. Select one platform's binaries for production
images to keep the jar small — [setup.md](setup.md).
