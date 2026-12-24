# Best practices — Ditto Java Server SDK

Opinionated defaults for production services. Each links to the reference that holds
the evidence; nothing here introduces API the references do not show.

## Contents

- [Instance ownership](#instance-ownership)
- [Async work](#async-work)
- [Retaining handles](#retaining-handles)
- [Writes](#writes)
- [Reads and observers](#reads-and-observers)
- [Error handling](#error-handling)
- [Sync](#sync)
- [Operations](#operations)

## Instance ownership

- One `Ditto` per process and persistence directory, created at startup and closed at
  shutdown — a Spring singleton with `destroyMethod = "close"`, or `finally` in a plain
  `main` ([spring-boot.md](references/spring-boot.md), [lifetimes.md](references/lifetimes.md)).
- Always pass an **absolute** `persistenceDirectory`; give every service instance on a
  host its own directory ([connect.md](references/connect.md)).
- If anything after `DittoFactory.create` fails during startup, close the instance before
  rethrowing, or the directory stays locked.
- Pin `ditto-java` and `ditto-binaries` to the same version; select one platform's
  binaries for production images ([setup.md](references/setup.md)).

## Async work

- Compose `CompletionStage`s (`thenApply`, `thenCompose`, `exceptionally`) and return
  them to the framework; block with `get(timeout)` only at the edges — `main`, tests,
  CLI tools ([concurrency.md](references/concurrency.md)).
- Keep Ditto callbacks (observer listener, presence observer, Data Streams callback)
  short: each observer's deliveries are serialized, so slow work delays the next one.
  Copy values out and hand heavy work to your own executor.
- SDK callback threads are daemon threads: a plain `main()` must keep the JVM alive
  itself (latch, server loop) or it exits.
- Put a timeout on every blocking wait: `get(10, TimeUnit.SECONDS)`, not bare `join()`.

## Retaining handles

- Keep every `DittoSyncSubscription`, `DittoStoreObserver`, `Flow.Subscription` and Data
  Streams acceptor/stream in the component that owns its lifetime, and close it there.
  Nothing is closed by garbage collection.
- Use try-with-resources for `executeRaw` results; never let a `DittoQueryResult` or item
  escape a handler or listener ([anti-patterns.md](references/anti-patterns.md)).

## Writes

- Use `INSERT … ON ID CONFLICT DO UPDATE` for upserts; plain `INSERT` fails on an
  existing `_id`.
- Pass values as arguments (`:name` placeholders with
  `DittoCborSerializable.buildDictionary()`), never by string concatenation
  ([store.md](references/store.md)).
- Group dependent reads and writes in a `transaction`, keep transactions short, and
  never call `ditto.getStore().execute` from inside one — it hangs forever; use the
  transaction's own `execute`. Read-write transactions run one at a time.
- Model documents with `data-modeling` (or <https://docs.ditto.live/key-concepts>)
  before writing code: field-level merges depend on the structure.

## Reads and observers

- One long-lived observer per view of the data, publishing immutable snapshots
  (records, JSON strings) through a `volatile` field or your own executor; request
  threads read the snapshot.
- Catch inside every listener — an escaping exception closes the observer.
- Use the `DittoSignalNext` overload when processing is slow, and type both lambda
  parameters ([observers.md](references/observers.md)).
- Read numbers defensively: other peers may write integers where you expect floats.
- Index fields you filter on in hot queries (`CREATE INDEX`, 5.0+).

## Error handling

- Inspect stage failures: unwrap `ExecutionException`/`CompletionException` and switch
  on the `DittoException` subclass and its reason ([errors.md](references/errors.md)).
- Treat `ActivationException` at startup as fatal configuration (bad or expired
  license). A wrong database ID may activate without error and then silently not sync
  with the rest of the mesh — check it explicitly; treat `StoreException` with `QueryInvalid` as a bug in the query.
- Do not depend on one exception subclass across SDK lines where the skill notes it
  changed; match the reason or message.

## Sync

- Subscribe to what the peer needs, not everything; subscriptions cannot use
  `ORDER BY`/`LIMIT` — sort in the local query ([sync.md](references/sync.md)).
- On 5.3+ give bulk or background subscriptions `LOW`/`BULK` priority.
- For Ditto Cloud set the expiration handler before `getSync().start()`
  ([connect.md](references/connect.md)).
- On a server, disable radios you do not use (BLE, LAN discovery, Wi-Fi Aware) and configure listeners and
  connections explicitly ([transports.md](references/transports.md)).

## Operations

- Route the Ditto core log into your logging framework at startup and keep the level at
  `INFO` or `WARNING` in production ([observability.md](references/observability.md)).
- Watch disk usage and `EVICT` data the peer no longer needs.
- Keep the offline license and cloud tokens in the environment or a secret store.
- Test against the exact SDK version you ship, with a fresh directory per test
  ([testing.md](references/testing.md)).
