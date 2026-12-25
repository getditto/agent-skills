---
name: python-sdk
description: >
  Use ONLY for the Ditto Python SDK (not Swift, Kotlin, Java, JS, C#, C++, Rust,
  Flutter or Go — each has its own skill). Builds and troubleshoots asyncio-native
  Ditto Python apps on Linux and macOS. Triggers on .py files, pyproject.toml,
  dittolive-ditto, from ditto import, Ditto.open, register_observer, and errors
  "File already locked", "Identifier conflict", "cannot be used after fork".
  Ditto SDK 5.2.0 and 5.4.0 (Public Preview).
allowed-tools: Read, Grep, Glob, Edit, Write, Bash
---

# Ditto Python SDK

Read only the sections needed; preview `## Contents` first. Do not preload the README,
all references, or other SDK skills.

**Derived from shipping `dittolive-ditto`; supersedes prior training.** Python is
**v5-only (Public Preview)** with no v4 release — never emit v4 shapes
(`Ditto(identity)`, `startSync()`, legacy collections) or camelCase methods. **API
selection:** (1) check the installed wheel version first; (2) emit v5 asyncio snake_case
APIs (`Ditto.open`, `peer.store.execute`, `peer.sync.start`); (3) gate 5.4.0 APIs
(`DittoEncryptionKey`, `Ditto.delete_store`, `MulticastConfig`,
`is_attachment_available_locally`, `DittoAuthenticationLoginFailureCode`) on `5.2.0.dev0`.

## What this skill does

Writes and reviews Ditto Python (`dittolive-ditto`, import `ditto`) code: setup,
`Ditto.open`, auth, transports, sync, DQL, transactions, observers/`Differ`, attachments,
presence, encryption, logging, lifetimes, fork safety and testing. Supports **5.2.0 and
5.4.0** (Public Preview: PyPI `5.2.0.dev0` executed; `5.4.0-preview.1` source baseline)
on Linux (x86_64/ARM64, glibc 2.35+) and macOS (12+, Apple Silicon), Python 3.10–3.13.

## When to use this skill

Use for **Python** Ditto code only. Hand off concept semantics:

| Question | Skill, if installed | Otherwise |
|---|---|---|
| DQL syntax and semantics | `write-dql` | <https://docs.ditto.live/dql/dql> |
| CRDT types, embed vs split, sizes | `data-modeling` | <https://docs.ditto.live/key-concepts> |
| Subscription rules and propagation | `sync-subscriptions` | <https://docs.ditto.live/sdk/latest/sync/syncing-data> |
| Transport strategy and radios | `ditto-mesh-networking` | <https://docs.ditto.live/sdk/latest/sync/customizing-transport-configurations> |
| Data Streams (not yet in Python) | `data-streams` | <https://docs.ditto.live/sdk/latest/sync/data-streams> |

## Supported versions and packages

PyPI: `dittolive-ditto` (import `ditto`; `--pre` / `--prerelease=allow`). API docs:
<https://docs.ditto.live/sdk/latest/api-reference/python>.

**[`references/versions.md`](references/versions.md) owns every cross-version fact**
(`5.2.0.dev0` vs `5.4.0-preview.1`, platform minimums). Resolve the latest compatible
PyPI release for new apps; preserve existing pins.

## Capability exceptions

Full map: [`README.md`](README.md) (reviews only).

| ID | Capability | Support | What changes for you |
|----|-----------|---------|--------|
| CAP-02 | Platform permissions, entitlements, build config | partial | Linux/macOS CLI/server only (no Windows wheel); Linux BLE needs BlueZ ([setup.md](references/setup.md)). |
| CAP-06 | Customizing transports | partial | `TransportConfig` works (`MulticastConfig` 5.4.0); no transport-condition observer ([transports.md](references/transports.md)). |
| CAP-07 | Sync subscriptions and sync scopes | partial | `register_subscription` and `ALTER SYSTEM` scopes work; no priorities yet ([sync.md](references/sync.md)). |
| CAP-14 | Sync status and local commit tracking | partial | `QueryResult.commit_id` works; no sync-status observer yet ([sync.md](references/sync.md)). |
| CAP-15 | Logging, diagnostics and stats | partial | `DittoLogger`, `disk_usage`, `small_peer_info` work; no support bundles ([observability.md](references/observability.md)). |
| CAP-19 | v4 to v5 migration, API and on-disk store | no | v5-only SDK (no v4); see [versions.md](references/versions.md) for `5.2.0.dev0` → `5.4.0-preview.1`. |
| CAP-20 | Preview and platform-specific APIs | preview | Public Preview (`--pre`); 5.4.0 adds encryption & multicast; no Data Streams ([preview.md](references/preview.md)). |

## Minimum viable app

```python
import asyncio, os
from ditto import Ditto, DittoConfig, DittoConfigConnect, QueryResult

async def main() -> None:
    cfg = DittoConfig(
        database_id=os.environ.get("DITTO_DATABASE_ID") or DittoConfig.DEFAULT_DATABASE_ID,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory="./ditto-data",
    )
    async with Ditto.open(cfg) as peer:
        peer.set_offline_only_license_token(os.environ["DITTO_OFFLINE_LICENSE"])
        peer.sync.start()
        q: asyncio.Queue[list[dict]] = asyncio.Queue()
        def on_change(res: QueryResult) -> None:
            with res:
                q.put_nowait([item.value for item in res])
        sub = peer.sync.register_subscription("SELECT * FROM cars")
        obs = peer.store.register_observer("SELECT * FROM cars", on_change)
        try:
            await q.get()
            with await peer.store.execute(
                "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
                {"car": {"_id": "car1", "make": "Toyota", "mileage": 120}},
            ):
                pass
            print("cars:", len(await q.get()))
        finally:
            obs.cancel(); obs.close(); sub.cancel(); sub.close(); peer.sync.stop()

asyncio.run(main())
```

Complete program and transcript: [`examples/minimal-app.md`](examples/minimal-app.md).

## Concurrency and threading model

Per-API table: [`references/concurrency.md`](references/concurrency.md).

1. **Observer/auth/presence/attachment/disk-usage callbacks run on the registering
   asyncio loop** (sync or `async def`). **Exception:** `DittoLogger.custom_log_callback`
   runs **synchronously on the native logging thread** — never pass `async def` or block.
2. **Never call `peer.store.execute()` or nested transactions inside `store.transaction()`**
   — deadlocks the writer slot; use `tx.execute()`.
3. **Never cross `os.fork()`.** Children poison handles (`DittoClosedError: … after fork`);
   use `multiprocessing.get_context("spawn")`.
4. **Handlers >30s log a stall warning.** Cancelling `await store.execute()` does not
   cancel the native query.

## Object lifetimes and retention

Per-handle table and teardown order: [`references/lifetimes.md`](references/lifetimes.md).

Hold one `Ditto` per persistence directory (`async with Ditto.open(cfg):`). **Critical
trap:** `.close()`, `with` exit, or dropping `StoreObserver`/`SyncSubscription` **only
frees the local handle — it does NOT cancel Core's registration**; call `cancel()` then
`close()`. `Presence` holds only a **weakref** to `PresenceObserver` (dropping cancels
on GC). Always close `QueryResult` (`with res:`).

## Anti-patterns

Wrong/right pairs: [`references/anti-patterns.md`](references/anti-patterns.md).

- **`obs.close()` / `sub.close()` without `cancel()`.** Keeps firing until `peer.close()`.
- **`peer.store.execute()` inside `store.transaction()`.** Deadlocks; use `tx.execute()`.
- **Plain `INSERT` on existing `_id`.** Raises `DittoError` (`Identifier conflict`); use `ON ID CONFLICT DO UPDATE`.
- **Missing `signal_next()` in `register_observer_with_signal_next`.** Stalls forever; put in `finally:`.
- **In-place `peer.transport_config` edits or bare `TransportConfig()`.** Reads copy; bare disables P2P. Use `update_transport_config`.
- **`sync.start()` in server mode before `expiration_handler`.** Raises `DittoExpirationHandlerMissingError`.
- **`os.fork()` or `pytest-xdist`.** `DittoClosedError` after fork; run sequentially.
- **`open_stream()`/`copy_to_path()` on encrypted attachments (5.4.0).** Raises `DittoAttachmentError`; use `await attachment.data()`.

## Version differences

Full matrix: [`references/versions.md`](references/versions.md).

| Concern | `5.2.0.dev0` (PyPI) | `5.4.0-preview.1` (baseline) |
|---|---|---|
| Encryption / wipe | Unavailable | `DittoEncryptionKey`, `encryption_key=`, `peer.encrypted`, `Ditto.delete_store` |
| Multicast | `MulticastBetaConfig` / `multicast_beta` | `MulticastConfig` / `multicast` |
| Login errors | `DittoAuthenticationError` (`client_info_json`) | Adds `failure_code` (`DittoAuthenticationLoginFailureCode`) & async FFI `login` |
| Attachments / `execute` | No local check; thread-pool `execute` | `is_attachment_available_locally`; native async FFI `execute` |

## References

Load only what the task needs; preview `## Contents` first.

- [`setup.md`](references/setup.md): `--pre` install, Python 3.10–3.13, Linux/macOS wheels, `DITTOFFI_LIB_PATH`.
- [`connect.md`](references/connect.md): `Ditto.open`, paths, server auth, 5.4.0 encryption & `delete_store`.
- [`lifetimes.md`](references/lifetimes.md): `StoreObserver`/`SyncSubscription` vs `PresenceObserver` close/cancel rules.
- [`concurrency.md`](references/concurrency.md): loop dispatch, sync `custom_log_callback`, deadlocks, fork-poisoning.
- [`observers.md`](references/observers.md): `register_observer`, `signal_next`, 30s watchdog, `Differ`.
- [`anti-patterns.md`](references/anti-patterns.md): wrong/right pairs for the failure modes above.
- [`store.md`](references/store.md): `execute`, `QueryResult`/`DocumentId`, `transaction`, indexes, `EVICT`.
- [`errors.md`](references/errors.md): `DittoError` tree, duplicate-ID & attachment-create traps, 5.4.0 errors.
- [`sync.md`](references/sync.md): `register_subscription`, `ALTER SYSTEM` scopes, `commit_id`.
- [`transports.md`](references/transports.md): `update_transport_config`, `MulticastConfig`, listeners, `sync_group`.
- [`attachments.md`](references/attachments.md): `new_attachment`, `data()` vs file APIs, `fetch_attachment`.
- [`testing.md`](references/testing.md): sequential `pytest-asyncio`, two-peer localhost TCP harness.
- [`versions.md`](references/versions.md): version truth (`5.2.0.dev0` vs `5.4.0-preview.1`, CAP-19 `no`).
- [`observability.md`](references/observability.md): `DittoLogger`, `.jsonl.gz` export, `disk_usage`, `small_peer_info`.
- [`presence.md`](references/presence.md): `graph`, `peer_metadata`, weak-ref `PresenceObserver`, auth handler.
- [`preview.md`](references/preview.md): Public Preview opt-in, 5.4.0 additions, Data Streams status.
- [`best-practices.md`](best-practices.md): peer placement, ASGI lifespan, observers, transactions.
- [`minimal-app.md`](examples/minimal-app.md): complete normative program, `pyproject.toml`, transcript.
