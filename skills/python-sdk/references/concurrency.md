# Concurrency and threading model — Ditto Python SDK

Detail behind `SKILL.md` § Concurrency and threading model. Every fact below is verified
from `sdks/python/src/ditto/` at `sdk-release-5.4.0-preview.1` and executed probes on
`5.2.0.dev0`.

## Contents

- [Per-API thread and event-loop dispatch table](#per-api-thread-and-event-loop-dispatch-table)
- [Async vs blocking calls and cancellation](#async-vs-blocking-calls-and-cancellation)
- [Transaction serialization and deadlocks](#transaction-serialization-and-deadlocks)
- [Process fork poisoning and multiprocessing](#process-fork-poisoning-and-multiprocessing)

## Per-API thread and event-loop dispatch table

| API / callback | Registration requires running loop? | Where callback runs | Accepts `async def`? |
|---|---|---|---|
| `store.register_observer` / `register_observer_with_signal_next` | Yes (`RuntimeError` if not) | Registering asyncio event loop | Yes (sync or async) |
| `presence.register_observer` / `observe` | Yes | Registering asyncio event loop | Yes (sync or async) |
| `presence.connection_request_handler` | Yes (on setter) | Registering asyncio event loop (~10s native timeout) | Yes (sync or async) |
| `store.fetch_attachment` | Yes | Registering asyncio event loop | Yes (sync or async) |
| `disk_usage.observe` | Yes | Registering asyncio event loop | Yes (sync or async) |
| `auth.expiration_handler` | Uses loop that opened `Ditto` | `Ditto`-opening asyncio event loop | Yes (sync or async) |
| `auth.observe_status` | Uses loop that opened `Ditto` | `Ditto`-opening asyncio event loop | Yes (sync or async) |
| **`DittoLogger.custom_log_callback`** | **No** | **Native logging thread (synchronously!)** | **No — sync only, never block** |

All asyncio-bridged callbacks schedule delivery with `asyncio.run_coroutine_threadsafe`
or `loop.call_soon_threadsafe`. If the owning event loop has closed before a delivery
runs, the SDK drops the delivery and frees its native `QueryResult` / `Attachment` /
`ConnectionRequest` (denying undelivered connection requests automatically).

## Async vs blocking calls and cancellation

- **`async` calls (never block the event loop):** `Ditto.open`, `peer.close` / `aclose`,
  `Ditto.delete_store` (5.4.0+), `store.execute`, `store.transaction`, `tx.execute`,
  `store.new_attachment`, `store.is_attachment_available_locally` (5.4.0+),
  `attachment.data`, `attachment.copy_to_path`, `auth.login`, `DittoLogger.export_to_file`.
- **Synchronous fast calls:** `sync.start`, `sync.stop`, `sync.register_subscription`,
  `store.register_observer`, `store.fetch_attachment`, `presence.graph`,
  `presence.set_peer_metadata`, `peer.transport_config` / `update_transport_config`,
  `disk_usage.item`, `set_offline_only_license_token`, `DittoLogger.log`.
- **Cancellation behavior:**
  - Cancelling `await Ditto.open(config)` detaches the native open and cleans up any
    orphaned native handle on a daemon thread without blocking cancellation.
  - Cancelling `await peer.store.execute(...)` cancels the Python future only; the
    submitted native query still finishes in Core and its result is safely disposed.
  - Cancelling a task inside `await peer.store.transaction(...)` shields the native
    `ROLLBACK` until Core acknowledges it, then re-raises `CancelledError`.
- **Native thread stack size:** `Ditto.open` automatically raises `threading.stack_size()`
  to at least 4 MiB before submitting blocking native open work (needed for deep native
  stacks).

## Transaction serialization and deadlocks

- Only **one read-write transaction** runs at a time against a store; a second waits.
- `peer.store.execute(...)` opens its own implicit native transaction. Calling
  `peer.store.execute(...)` or a nested `peer.store.transaction(...)` from inside a
  read-write transaction scope **deadlocks** waiting on the transaction slot you already
  hold. Always call `await tx.execute(...)`.
- Read-only transactions (`is_read_only=True`) run concurrently with each other.

## Process fork poisoning and `multiprocessing`

Ditto Core spawns background Rust/Tokio threads that do **not** survive POSIX `os.fork()`.
The Python SDK registers an `os.register_at_fork(after_in_child=...)` hook that:

1. Poisons every inherited `Ditto` instance in the child (`peer.closed == True`) without
   running fork-unsafe native destructors.
2. Marks the child process so any attempt to use an inherited `Ditto` /
   `DittoEncryptionKey` or call `Ditto.open()` / `Ditto.delete_store()` raises
   `DittoClosedError` (`... cannot be used after fork ...`).

If you need multi-process parallelism, configure `multiprocessing.get_context("spawn")`
and open each `Ditto` instance inside the spawned worker (with a distinct persistence
directory).
