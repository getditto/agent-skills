# Best practices — Ditto Python SDK

Architectural judgements with no single right answer. Mechanical footguns with named
symptoms belong in `SKILL.md` § Anti-patterns and [`references/anti-patterns.md`](references/anti-patterns.md).

## Contents

- [Where the Ditto instance lives](#where-the-ditto-instance-lives)
- [Integrating with FastAPI, aiohttp, and asyncio services](#integrating-with-fastapi-aiohttp-and-asyncio-services)
- [Observer shape and state projection](#observer-shape-and-state-projection)
- [When to use a transaction](#when-to-use-a-transaction)
- [Process topology and scaling](#process-topology-and-scaling)

## Where the Ditto instance lives

Create **one `Ditto` instance per persistence directory** at the application's
composition root and pass it (or a repository wrapping `peer.store`) via dependency
injection. Opening a second instance against the same persistence directory fails with
`DittoPersistenceDirectoryLockedError`, and opening/closing per request pays SQLite
startup, WAL recovery, and mesh teardown on every call.

Use `async with Ditto.open(config) as peer:` for scripts, CLI tools, and bounded jobs so
shutdown always runs even on `CancelledError` or unhandled exceptions.

## Integrating with FastAPI, aiohttp, and asyncio services

Bind the `Ditto` lifecycle to the ASGI/server lifespan rather than module import time —
importing `ditto` deliberately does not load `libdittoffi`, and `Ditto.open()` requires a
running event loop:

```python
from contextlib import asynccontextmanager
from fastapi import FastAPI
from ditto import Ditto, DittoConfig, DittoConfigConnect

@asynccontextmanager
async def lifespan(app: FastAPI):
    config = DittoConfig(
        database_id="REPLACE_ME_WITH_YOUR_DATABASE_ID",
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory="/var/lib/my-service/ditto",
    )
    async with Ditto.open(config) as peer:
        peer.set_offline_only_license_token("REPLACE_ME_WITH_LICENSE")
        peer.sync.start()
        app.state.ditto = peer
        yield
        peer.sync.stop()
```

Keep server workers at **`--workers 1`** for a shared persistence directory, or give each
spawned worker its own persistence directory if horizontal processes are required. Never
use pre-fork worker modes (such as Gunicorn `preload_app=True` with fork) after opening
Ditto — forked children poison inherited handles.

## Observer shape and state projection

- **Extract plain Python values inside `with result:`** and push them to an
  `asyncio.Queue`, cache, or WebSocket broadcast task. Never keep `QueryResult` or
  `QueryResultItem` objects around across awaits.
- **Prefer narrow, parameterized `SELECT` queries** over one unfiltered collection
  observer when only a subset of rows drives downstream work: each observer callback
  delivers the full matching snapshot.
- **Use `register_observer_with_signal_next`** when downstream work is slower than
  incoming writes (for example, forwarding snapshots to an external HTTP webhook or
  rendering a TUI). Ditto coalesces intermediate writes while waiting for `signal_next()`,
  so you always process the latest state without building an unbounded queue.
- **Pair `Differ` with sorted queries (`ORDER BY`)** when computing incremental UI or
  diff events; unsorted result sets produce noisy `moves`.

## When to use a transaction

Each standalone `await peer.store.execute(...)` already opens and commits an implicit
one-off transaction. Reach for `await peer.store.transaction(...)` when:

- Multiple mutations must succeed or roll back atomically (for example, moving an item
  between collections or updating a document alongside an audit row).
- A read-modify-write sequence must read a consistent snapshot before writing.
- Several read queries must observe the same point-in-time snapshot — pass
  `is_read_only=True` so concurrent read-only transactions do not serialize behind each
  other.

Keep transaction scopes short and free of network I/O: only one read-write transaction
runs at a time, and other writers wait until the scope returns.

## Process topology and scaling

- Treat each `Ditto` persistence directory as single-process owned.
- If you need CPU-bound Python work alongside Ditto, offload it with
  `asyncio.to_thread(...)` or a `multiprocessing.get_context("spawn")` pool that never
  touches `Ditto` handles (pass plain dicts/bytes across process boundaries).
- For multi-peer local integration tests or edge gateways running multiple isolated
  databases in one process, open distinct `Ditto` instances with distinct persistence
  directories on the same event loop.
