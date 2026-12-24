# Object lifetimes and retention — Ditto Java Server SDK

> **Sources for this file.** Executed behavior probes against 5.0.4, 5.1.1, 5.2.0, 5.3.1
> and 5.4.0-preview.1 (Data Streams rows: 5.4.0-preview.1 only); `com.ditto.java`
> sources at 5.4.0-preview.1 (`Ditto`, `DittoResource`, `DittoStoreObserver`,
> `DittoSyncSubscription`, `DittoQueryResult`, `DittoDataStreamCandidate`).

## Contents

- [One instance per directory, owned for the process](#one-instance-per-directory-owned-for-the-process)
- [What to retain, and the symptom if you don't](#what-to-retain-and-the-symptom-if-you-dont)
- [What must never outlive its callback](#what-must-never-outlive-its-callback)
- [Where to close, per host](#where-to-close-per-host)
- [After close](#after-close)

## One instance per directory, owned for the process

Create one `Ditto` per database directory and keep it for the life of the service. A
second `DittoFactory.create` on a directory that is still open fails (executed):

```text
DittoException$StoreException: File already locked, working dir = …, retried 5 times.
```

`Ditto` has `close()` (from `DittoResource`) but is **not** `AutoCloseable` on any 5.x
line — `try (Ditto ditto = …)` does not compile. Close it in `finally`, from a
container's destroy hook (`@Bean(destroyMethod = "close")` in Spring —
[spring-boot.md](spring-boot.md)), or from a JVM shutdown hook. `close()` is idempotent
(executed).

## What to retain, and the symptom if you don't

| Handle | Retain? | If dropped |
|---|---|---|
| `Ditto` | Yes, one per directory | Nothing closes it; the directory stays locked until the JVM exits |
| `DittoSyncSubscription` | Yes, while the data should sync | **Keeps syncing.** Dropping the reference does not unregister it, and you can no longer `close()` it except via `ditto.getSync().getSubscriptions()` |
| `DittoStoreObserver` | Yes, while you want callbacks | **Keeps firing** (executed: a dropped observer still delivered callbacks after `System.gc()`) |
| `Flow.Subscription` from `observe(...)` | Yes | Cancel it to remove the observer (executed) |
| `DittoQueryResult` from `executeRaw` | Only until read | Native memory held until `close()`; use try-with-resources (it *is* `AutoCloseable`) |
| `DittoAttachment` | Until its data is read | Close it when done |
| Data Streams acceptor / stream (5.4) | While in use | Acceptor keeps accepting; streams stay open. Close both explicitly |

The rule: **anything you register, you close.** Nothing in the Java SDK is tied to
garbage collection.

## What must never outlive its callback

| Object | Lifetime | Symptom when kept |
|---|---|---|
| `DittoQueryResult` / `DittoQueryResultItem` passed to a `registerObserver` listener | Closed when the listener returns | `IllegalStateException: Query result item has already been closed.` |
| Result passed to an `execute(query, args, handler)` handler | Closed when the handler returns | Same message |
| `DittoDataStreamCandidate` passed to `bindTopic` / `connect` callbacks (5.4) | Closed when the callback returns unless you call `take()` | `Attempted to use a DittoDataStreamCandidate after it was closed. Data Stream candidates are closed when the callback that produced them returns unless take() is called.` |

Copy what you need — `item.getJsonString()`, values via `getValue().get("k").asString()`,
or your own record — before returning. Opened Data Streams outlive both the candidate
and the acceptor (executed: closing the acceptor kept open streams working).

## Where to close, per host

| Host | Ditto | Subscriptions and observers |
|---|---|---|
| Spring Boot | `@Bean(destroyMethod = "close")` | `@PreDestroy` on the bean that registered them; Spring destroys dependents first, so they close before `Ditto` |
| Plain `main` | `finally` or `Runtime.getRuntime().addShutdownHook` | Before `ditto.close()`, or let `ditto.close()` close them |
| JUnit | `@AfterEach` | Same; one directory per test ([testing.md](testing.md)) |

Closing `Ditto` closes every subscription and observer it owns (executed:
`observer.isClosed()` became `true`), so explicit closing matters most for handles whose
owner lives shorter than `Ditto` — a request-scoped observer, a feature toggled off.

## After close

Executed on every line:

- `store.execute(...)` returns a failed stage: `FatalException: Fatal error: Resource …
  is not active, cannot proceed! Current state is Closed`.
- `registerObserver(...)` throws `IllegalStateException: CDitto was already closed.`
- A failed `DittoFactory.create` leaves nothing to close; a failure *after* `create`
  (bad license, `sync.start()`) leaves an open instance — close it before rethrowing, or
  the directory stays locked for the next attempt.
