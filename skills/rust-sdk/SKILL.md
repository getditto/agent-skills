---
name: rust-sdk
description: >
  Use ONLY for the Ditto Rust SDK (not Swift, Kotlin, Java, JS, C#, C++, Flutter or Go
  — each has its own skill). Builds and debugs Ditto apps in Rust with Tokio on
  Linux and macOS. Triggers on .rs files, Cargo.toml, dittolive-ditto, DittoConfig, Ditto::open, register_observer, signal_next, and errors
  like "transparent struct needs at most one non-trivial field", "Identifier conflict …
  FAIL conflict policy", "Process aborting due to panic".
  Ditto SDK 4.14.x, 5.0.x, 5.1.x, 5.2.0 and 5.3.0-rc.5.
allowed-tools: Read, Grep, Glob, Edit, Write, Bash
---

# Ditto Rust SDK

This guidance is derived from the shipping crate and executed tests, and supersedes
prior training on the Ditto Rust API. Establish the project's version from `Cargo.lock`
first and emit v5 code by default. Never emit the removed builder surface
(`Ditto::builder()`, `with_identity`, `OnlinePlayground`, `AppId`,
`store().collection(..)`). Version-scoped names: the `_v2` methods (`execute_v2`,
`register_observer_v2`) only on 4.14.x, where they are current; `identity::` only on
5.0.x, `auth::` from 5.1.0. Do not invent APIs from memory.

Read only the reference sections a task needs; do not preload references or README.

## What this skill does

Writes and reviews `dittolive-ditto` code, including Tokio integration and testing, for
**4.14.x (LTS), 5.0.x, 5.1.x, 5.2.0 and 5.3.0-rc.5** on **Linux** (x86_64, aarch64) and **macOS**
(aarch64; 4.14.x also x86_64).

## When to use this skill

Use it for **Rust** Ditto code. Hand concepts off, with a public URL fallback:

| Question | Skill, if installed | Otherwise |
|---|---|---|
| DQL syntax, operators, statement semantics | `write-dql` | <https://docs.ditto.live/dql/dql> |
| CRDT type choice, embed vs split, document size | `data-modeling` | <https://docs.ditto.live/key-concepts/document-model> |
| What a subscription is, mesh propagation | `sync-subscriptions` | <https://docs.ditto.live/sdk/latest/sync/syncing-data> |
| Transport strategy, platform radios | `ditto-mesh-networking` | <https://docs.ditto.live/sdk/latest/sync/customizing-transport-configurations> |
| Data Streams semantics | `data-streams` | <https://docs.ditto.live/sdk/latest/sync/data-streams> |
| v4 → v5 migration procedure | — | <https://docs.ditto.live/sdk/latest/migration-guides/rust-v4> |

## Supported versions and packages

Crate `dittolive-ditto` (crates.io); its `-sys` crate downloads the prebuilt
`libdittoffi` at build time. API reference:
<https://software.ditto.live/rust/Ditto/5.2.0/x86_64-unknown-linux-gnu/docs/dittolive_ditto/index.html>.
**[`references/versions.md`](references/versions.md) owns every fact that differs
across version lines.** 5.2.0 is the latest stable baseline and 5.3.0-rc.5 the latest
inspected prerelease, not a claim about today's latest: existing `Cargo.lock` pins win;
for a new app resolve the latest stable with `cargo add dittolive-ditto`
([setup.md](references/setup.md)), or say lookup failed. Do not select a prerelease by
default; use rc5 only through an explicit pin for evaluation of its documented changes.

## Capability exceptions

Full twenty-row evidence map: [README.md](README.md), for capability reviews only.

| ID | Capability | Support | Required caveat |
|---|---|---|---|
| CAP-20 | Preview and platform-specific APIs | preview | Data Streams: Cargo feature `preview-datastreams` (5.0.x+), "no semver guarantees". Multicast: private beta, 5.1.0+. [preview.md](references/preview.md) |

## Minimum viable app

Open → license → subscribe → observe → write; the callback hands data to async code:

```rust
#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let config = DittoConfig::new(
        "REPLACE_ME_WITH_YOUR_DATABASE_ID",
        DittoConfigConnect::SmallPeersOnly { private_key: None },
    )
    .with_persistence_directory(std::env::temp_dir().join("ditto-minimal-app"));
    let ditto = Ditto::open(config).await?;
    ditto.set_license_from_env("DITTO_OFFLINE_LICENSE")?;
    ditto.sync().start()?;

    let subscription = ditto.sync().register_subscription("SELECT * FROM cars")?;
    let (tx, mut rx) = tokio::sync::watch::channel(0_usize);
    let observer = ditto.store().register_observer("SELECT * FROM cars", move |result| {
        tx.send_replace(result.item_count()); // never block or panic here
    })?;
    ditto.store().execute((
        "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
        serde_json::json!({ "car": { "_id": "car1", "make": "Toyota" } }),
    )).await?;
    rx.wait_for(|n| *n >= 1).await?;

    observer.cancel(); // dropping the Arc does NOT stop it
    subscription.cancel();
    Ok(())
}
```

Complete program, `Cargo.toml`, `rust-toolchain.toml`, `.cargo/config.toml` and
transcripts (5.2.0, 5.1.0, 5.0.4): [`examples/minimal-app.md`](examples/minimal-app.md).

## Concurrency and threading model

Per-API table: [concurrency.md](references/concurrency.md). Executed on 5.0.4–5.2.0 and
5.3.0-rc.5, with the version split below:

- **Callbacks run on Ditto-owned threads outside any Tokio runtime** (observers:
  `live query callback N`). They are synchronous `FnMut + Send + Sync + 'static`, never
  concurrent per observer. `tokio::spawn` there panics; use `watch::send_replace`,
  `mpsc::try_send` or a captured `Handle`.
- **Before 5.3.0, `store().execute` does all its work inside the first poll**, on the
  polling thread; move bulk writes and large scans to `spawn_blocking`. On rc5 it submits
  on first poll and suspends without blocking the runtime. Dropping an unpolled future
  does nothing; dropping a submitted rc5 future abandons its result but does not cancel
  the native write.
- **Not cancel-safe:** cancelling `Ditto::open` (timeout, `select!`) aborts the process;
  cancelling a `transaction` future wedges every later transaction. Never race them.
- Inside `transaction(async |txn| …)` use `txn.execute` only: `ditto.store().execute`
  there **deadlocks**.
- No runtime flavour is required. `open_sync` blocks the caller; prefer `open().await`.

## Object lifetimes and retention

One `Ditto` per process and persistence directory (a second open fails
`LockedDittoWorkingDirectory`). `Ditto` is `Send + Sync` but not `Clone`: share
`Arc<Ditto>`. Dropping it stops sync and shuts down, so keep it alive for the program.
**Dropping `Arc<StoreObserver>` or `Arc<SyncSubscription>` does not cancel them**
(despite the observer rustdoc) — `let _ = register_observer(..)` leaks a live observer.
Call `cancel()`, or hold a cancel-on-drop guard ([tokio.md](references/tokio.md)).
`QueryResult` is owned and `Send`; moving it out of a callback is safe. Attachment
fetchers keep running when dropped. Handle table: [lifetimes.md](references/lifetimes.md).

## Anti-patterns

Read [anti-patterns.md](references/anti-patterns.md) for wrong/right forms.

- rustc 1.98+: `error[E0690]: transparent struct needs at most one non-trivial field` in
  `dittolive-ditto-sys`. Pin `rust-toolchain.toml` to 1.91.0
  ([setup.md](references/setup.md#the-toolchain-pin)).
- Linux without `-C link-arg=-Wl,--allow-multiple-definition` in `.cargo/config.toml`:
  `duplicate symbol: __rustc::rust_panic` (rust-lld) or `multiple definition of
  std::io::error::Error::new` (GNU ld) — no binary links.
- Any panic after `Ditto::open` — a callback, a `tokio::spawn` task, a test `assert!` —
  is `Process aborting due to panic` (SIGABRT), not a `JoinError`.
- Dropping `signal_next` without calling it stops that observer forever, silently.
- Plain `INSERT` of an existing `_id`: `Identifier conflict … using FAIL conflict
  policy`; use `ON ID CONFLICT DO UPDATE` or `UPDATE`.
- `TransportConfig::default()` is not `new()`: mDNS off, retry 0, port 0. Edit with
  `update_transport_config`.
- `DittoConfig { .. }` literal: `E0639` (`#[non_exhaustive]`); use `DittoConfig::new`.

Also there: `NotActivated`, non-`SELECT` observers, undeclared `ATTACHMENT` fields.

## Version differences

| Concern | 4.14.x | 5.0.x / 5.1.x / 5.2.0 | 5.3.0-rc.5 |
|---|---|---|---|
| DQL | `execute_v2`, `register_observer_v2`, `register_subscription_v2` | `execute`, `register_observer`, `register_subscription` | same as 5.2.0 |
| Mutating DQL | needs `disable_sync_with_v3()` first (executed error) | works by default | works by default |
| Auth module | `identity` | `identity` (5.0.x); `auth` from 5.1.0 | `auth`; adds `login_async` and classified login errors |
| MSRV; macOS x86_64 prebuilt | 1.85; yes | 1.91; no | 1.91; no |

Support bundles are 5.2.0+. Subscription priorities and nonblocking store execution are
5.3.0+; `DatabaseId::{default_auth_url, default_sync_url}` remain deprecated in favor of
Portal-supplied configuration and are scheduled for removal in v6. 5.1.0 alone hangs on a second `open` of a locked
directory. Full delta and on-disk migration: [`references/versions.md`](references/versions.md).

## References

Load a reference only when its topic is in play; preview a long file and read the
matching section.

- [tokio.md](references/tokio.md): cancel-on-drop guard, observer → `mpsc` bridge,
  `spawn_blocking`, shared state, graceful shutdown.
- [concurrency.md](references/concurrency.md), [lifetimes.md](references/lifetimes.md):
  the full tables behind the two sections above.
- [anti-patterns.md](references/anti-patterns.md), then [errors.md](references/errors.md):
  diagnose a symptom.
- [setup.md](references/setup.md): toolchain, link flag, offline native library, targets.
- [connect.md](references/connect.md): config, license, Server auth handler, shutdown.
- [store.md](references/store.md): arguments, decoding, transactions (`Ok(&Rollback)`
  commits), indexes, `EVICT`.
- [observers.md](references/observers.md), [sync.md](references/sync.md),
  [attachments.md](references/attachments.md), [presence.md](references/presence.md),
  [transports.md](references/transports.md), [testing.md](references/testing.md).
- [observability.md](references/observability.md): logs into `tracing`; support bundles
  (5.2.0+) and dial9 traces (5.2.0 evidence; traces need 60 s of uptime).
- [versions.md](references/versions.md), [preview.md](references/preview.md),
  [best-practices.md](best-practices.md), [minimal-app.md](examples/minimal-app.md).
