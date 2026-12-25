# Object lifetimes and retention — Ditto Python SDK

Detail behind `SKILL.md` § Object lifetimes and retention. Python's SDK has an
asymmetric handle model across observers and subscriptions — read the table below
carefully before wrapping handles in `with` blocks.

## Contents

- [Per-handle retention and close semantics](#per-handle-retention-and-close-semantics)
- [Why StoreObserver and SyncSubscription require cancel() before close()](#why-storeobserver-and-syncsubscription-require-cancel-before-close)
- [Recommended teardown order](#recommended-teardown-order)

## Per-handle retention and close semantics

| Handle | Must caller retain strongly? | What `.close()` / `with` exit / GC does | How to stop native work |
|---|---|---|---|
| `Ditto` | **Yes** (app/lifespan scope) | `await peer.close()` / `async with` stops sync and frees Core | `await peer.close()` |
| `StoreObserver` | Yes (to call `cancel()`) | **Frees local handle ONLY — does NOT cancel!** | `obs.cancel()` **then** `obs.close()` |
| `SyncSubscription` | Yes (to call `cancel()`) | **Frees local handle ONLY — does NOT cancel!** | `sub.cancel()` **then** `sub.close()` |
| `PresenceObserver` | **Yes (`Presence` holds weakref!)** | **Cancels AND frees native observer** | `obs.close()` (alias `stop`) |
| `DiskUsageObserver` | **Yes** | **Stops AND frees native observer** | `obs.stop()` (aliases `cancel`, `close`) |
| `AuthenticationStatusObserver` | Optional (`Authenticator` retains it) | **Cancels subscription** | `obs.close()` (alias `cancel`) |
| `AttachmentFetcher` | No (`Store` retains until terminal event or `stop()`) | **Cancels in-flight fetch** | `fetcher.stop()` (aliases `cancel`, `close`) |
| `QueryResult` | Scope-local | Frees result + all materialized `QueryResultItem`s | `with result:` (including inside observers!) |
| `QueryResultItem` | Do not outlive `QueryResult` | Frees item handle | Closed automatically by `QueryResult.close()` |
| `Attachment` | Scope-local | Frees native attachment handle | `with attachment:` / `attachment.close()` |
| `Differ` | One per observer | Frees native differ handle | `with Differ() as d:` / `d.close()` |
| `DittoEncryptionKey` (5.4.0+) | Only until `Ditto.open()` finishes | Zeroes/frees key handle; open peers keep own copy | `with DittoEncryptionKey.raw(...) as k:` |

Subsystem accessors (`peer.store`, `peer.sync`, `peer.presence`, `peer.auth`,
`peer.disk_usage`, `peer.small_peer_info`) hold **weak references** to `peer`. Using
them after `await peer.close()` raises `DittoClosedError` (except `peer.sync.is_active`,
which returns `False`, and `peer.sync.stop()`, which is a no-op).

Do **not** cache `peer.sync.subscriptions` or `peer.store.observers` — each access queries
Core and returns a fresh tuple of live handles.

## Why `StoreObserver` and `SyncSubscription` require `cancel()` before `close()`

This is the single most common lifetime bug in Python Ditto code (proven by
`test_observer_close_without_cancel_keeps_delivering` and
`test_subscription_close_without_cancel_keeps_active`):

- Calling `observer.close()`, leaving `with observer:`, or letting `observer` go out of
  scope only calls `dittoffi_store_observer_free(handle)` — it does **not** call
  `dittoffi_store_observer_cancel(handle)`.
- The native registration stays alive inside Ditto Core, continuing to fire callbacks or
  sync documents and accumulating resources until `await peer.close()`.
- If a handle was already closed or dropped without cancelling, you can recover and stop
  it via `for obs in peer.store.observers: obs.cancel(); obs.close()` (and similarly for
  `peer.sync.subscriptions`).

## Recommended teardown order

```python
try:
    ...
finally:
    # 1. Cancel and close store observers and sync subscriptions.
    observer.cancel()
    observer.close()
    subscription.cancel()
    subscription.close()
    # 2. Close presence / disk-usage / auth-status observers and any Differ.
    presence_observer.close()
    differ.close()
    # 3. Stop sync, then close Ditto (or let `async with Ditto.open(...)` exit).
    peer.sync.stop()
```
