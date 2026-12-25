# Anti-patterns — Ditto Python SDK

Wrong-and-right code pairs with exact observed symptoms behind `SKILL.md` § Anti-patterns.

## Contents

- [Closing a StoreObserver or SyncSubscription without cancel()](#closing-a-storeobserver-or-syncsubscription-without-cancel)
- [Calling peer.store.execute() inside peer.store.transaction()](#calling-peerstoreexecute-inside-peerstoretransaction)
- [Plain INSERT on an existing _id](#plain-insert-on-an-existing-_id)
- [Dropping a PresenceObserver reference](#dropping-a-presenceobserver-reference)
- [Omitting signal_next() on an exit path](#omitting-signal_next-on-an-exit-path)
- [Mutating peer.transport_config in place or assigning TransportConfig()](#mutating-peertransport_config-in-place-or-assigning-transportconfig)
- [Calling sync.start() in server mode without expiration_handler](#calling-syncstart-in-server-mode-without-expiration_handler)
- [Passing an async def callback to DittoLogger.custom_log_callback](#passing-an-async-def-callback-to-dittologgercustom_log_callback)
- [Crossing os.fork() or running pytest-xdist](#crossing-osfork-or-running-pytest-xdist)
- [Using file APIs on an encrypted store attachment (5.4.0)](#using-file-apis-on-an-encrypted-store-attachment-540)

## Closing a `StoreObserver` or `SyncSubscription` without `cancel()`

**Symptom:** Observer callbacks keep firing and sync subscriptions keep pulling documents
even after `.close()` or exiting `with observer:`, accumulating native registrations until
`peer.close()`.

```python
# WRONG — close() and `with` exit only free the Python wrapper handle.
with peer.store.register_observer("SELECT * FROM cars", on_change):
    ...

# RIGHT — cancel() stops Core; close() frees the handle.
observer = peer.store.register_observer("SELECT * FROM cars", on_change)
try:
    ...
finally:
    observer.cancel()
    observer.close()
```

## Calling `peer.store.execute()` inside `peer.store.transaction()`

**Symptom:** The coroutine hangs indefinitely (deadlock against the store's single
read-write transaction slot).

```python
# WRONG — opens a second transaction while the outer one holds the writer slot.
async def bad_tx(tx):
    await peer.store.execute("INSERT INTO cars DOCUMENTS ({'_id': 'c1'})")

# RIGHT — execute on the Transaction object passed to the scope.
async def good_tx(tx):
    with await tx.execute("INSERT INTO cars DOCUMENTS ({'_id': 'c1'})"):
        pass
```

## Plain `INSERT` on an existing `_id`

**Symptom:** Raises **`DittoError`** (not `DittoStoreError`!):
`<dql> Query failed: ... Identifier conflict on document "dup1": using FAIL conflict policy`.

```python
# WRONG — fails on duplicate _id, and `except DittoStoreError` misses it!
await peer.store.execute("INSERT INTO cars DOCUMENTS (:car)", {"car": doc})

# RIGHT — upsert explicitly when _id may already exist.
with await peer.store.execute(
    "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
    {"car": doc},
):
    pass
```

## Dropping a `PresenceObserver` reference

**Symptom:** Presence callbacks stop arriving silently as soon as CPython garbage-collects
the unreferenced `PresenceObserver` (because `Presence` holds only a weak reference).

```python
# WRONG — return value discarded; GC cancels the observer.
peer.presence.register_observer(on_presence)

# RIGHT — keep a strong reference for the desired lifetime, then close().
presence_obs = peer.presence.register_observer(on_presence)
```

## Omitting `signal_next()` on an exit path

**Symptom:** No error, no log, and no further callbacks ever arrive after the handler
returns without calling `signal_next()`.

```python
# WRONG — early return skips signal_next() and permanently stalls delivery.
def bad_handler(result, signal_next):
    with result:
        if not result:
            return
        process(result)
    signal_next()

# RIGHT — always signal_next() in finally:.
def good_handler(result, signal_next):
    try:
        with result:
            if result:
                process(result)
    finally:
        signal_next()
```

## Mutating `peer.transport_config` in place or assigning `TransportConfig()`

**Symptom:** Either your radio change is silently ignored (reading `peer.transport_config`
returns a fresh copy), or every P2P transport is silently disabled (bare
`TransportConfig()` initializes all radios to `enabled=False`).

```python
# WRONG 1 — mutates a temporary copy; Core is unchanged.
peer.transport_config.peer_to_peer.bluetooth_le.enabled = False

# WRONG 2 — disables LAN, AWDL, and BLE unintentionally.
cfg = TransportConfig()
cfg.connect.tcp_servers.add("10.0.0.5:4040")
peer.transport_config = cfg

# RIGHT — read-modify-write via update_transport_config.
def update(cfg: TransportConfig) -> None:
    cfg.peer_to_peer.bluetooth_le.enabled = False
    cfg.connect.tcp_servers.add("10.0.0.5:4040")

peer.update_transport_config(update)
```

## Calling `sync.start()` in server mode without `expiration_handler`

**Symptom:** Raises `DittoExpirationHandlerMissingError`:
`<authentication> The operation failed because an authentication expiration handler has not yet been set.`

```python
# WRONG
peer.sync.start()

# RIGHT — authenticate first (avoids duplicate cold-start login), then install
# expiration_handler before sync.start().
await peer.auth.login(token, AuthenticationProvider.DEVELOPMENT)
peer.auth.expiration_handler = on_expiration
peer.sync.start()
```

## Passing an `async def` callback to `DittoLogger.custom_log_callback`

**Symptom:** `RuntimeWarning: coroutine '...' was never awaited` and log lines are never
processed — `custom_log_callback` is invoked synchronously on a native thread, not on an
asyncio event loop.

```python
# WRONG
async def bad_log(level, msg): ...
DittoLogger.custom_log_callback = bad_log

# RIGHT — synchronous, non-blocking callback only.
def good_log(level, msg):
    python_logger.log(map_level(level), msg)

DittoLogger.custom_log_callback = good_log
```

## Crossing `os.fork()` or running `pytest-xdist`

**Symptom:** Child process raises `DittoClosedError` mentioning `cannot be used after fork`
on any Ditto call, or tests collide on process-global native logger/runtime state.

```python
# WRONG — fork after opening Ditto, or `pytest -n auto`.
pid = os.fork()

# RIGHT — spawn workers and open fresh Ditto peers inside them; run pytest sequentially.
ctx = multiprocessing.get_context("spawn")
```

## Using file APIs on an encrypted store attachment (5.4.0)

**Symptom:** Raises `DittoAttachmentError: Attachment file APIs are unavailable for encrypted stores. Use data() instead.`

```python
# WRONG on an encrypted peer (peer.encrypted is True)
with attachment.open_stream() as f:
    raw = f.read()

# RIGHT — works on both encrypted and unencrypted stores.
raw = await attachment.data()
```
