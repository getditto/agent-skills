"""Executable reference samples synced into skills/python-sdk/references/*.md."""

from __future__ import annotations

import asyncio
import socket
from datetime import timedelta
from pathlib import Path
from typing import Any

from ditto import (
    AttachmentFetchCompleted,
    AttachmentFetchEvent,
    AttachmentFetchProgress,
    AuthenticationProvider,
    ConnectionRequest,
    ConnectionRequestAuthorization,
    Differ,
    DiskUsageItem,
    Ditto,
    DittoConfig,
    DittoConfigConnect,
    DittoError,
    DittoLogger,
    DittoPersistenceDirectoryLockedError,
    DittoQueryInvalidError,
    DittoStoreError,
    LogLevel,
    PresenceGraph,
    QueryResult,
    Transaction,
    TransactionCompletionAction,
    TransportConfig,
)


def _free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return int(sock.getsockname()[1])


async def test_sample_connect_offline(
    tmp_path: Path, offline_license: str, database_id: str
) -> None:
    persistence_dir = str(tmp_path / "offline-sample")
    # snippet:start python-connect-offline
    config = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=persistence_dir,
    )
    async with Ditto.open(config) as peer:
        peer.set_offline_only_license_token(offline_license)
        peer.sync.start()
        assert peer.activated
        assert peer.sync.is_active
    # snippet:end python-connect-offline


async def test_sample_connect_server_setup(tmp_path: Path, database_id: str) -> None:
    # snippet:start python-connect-server
    async def run_server_peer(
        database_id: str, server_url: str, dev_token: str, persistence_dir: str
    ) -> None:
        config = DittoConfig(
            database_id=database_id,
            connect=DittoConfigConnect.server(server_url),
            persistence_directory=persistence_dir,
        )
        async with Ditto.open(config) as peer:
            assert peer.auth is not None

            async def on_expiration(instance: Ditto, time_until_expiration: timedelta) -> None:
                assert instance.auth is not None
                await instance.auth.login(dev_token, AuthenticationProvider.DEVELOPMENT)

            # Authenticate first to avoid duplicate concurrent login on cold start,
            # then install expiration_handler BEFORE sync.start().
            await peer.auth.login(dev_token, AuthenticationProvider.DEVELOPMENT)
            peer.auth.expiration_handler = on_expiration
            peer.sync.start()
    # snippet:end python-connect-server

    assert callable(run_server_peer)
    # Verify offline open + handler install/clear without contacting a remote server.
    config = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.server("https://example.cloud.ditto.live"),
        persistence_directory=str(tmp_path / "server-sample"),
    )
    async with Ditto.open(config) as peer:
        assert peer.auth is not None
        fired: asyncio.Event = asyncio.Event()
        peer.auth.expiration_handler = lambda _peer, _remaining: fired.set()
        assert peer.auth.expiration_handler is not None
        await asyncio.wait_for(fired.wait(), timeout=5.0)


async def test_sample_transports_update(peer: Ditto) -> None:
    # snippet:start python-transports-update
    def configure(config: TransportConfig) -> None:
        config.peer_to_peer.bluetooth_le.enabled = False
        config.peer_to_peer.lan.enabled = True
        config.peer_to_peer.lan.mdns_enabled = True
        config.connect.retry_interval = timedelta(seconds=3)
        config.global_config.sync_group = 1

    peer.update_transport_config(configure)
    # snippet:end python-transports-update
    assert peer.transport_config.global_config.sync_group == 1


async def test_sample_sync_subscription(peer: Ditto) -> None:
    # snippet:start python-sync-subscription
    peer.sync.start()
    subscription = peer.sync.register_subscription(
        "SELECT * FROM cars WHERE mileage > :min_mileage",
        {"min_mileage": 100},
    )
    try:
        assert not subscription.is_cancelled
    finally:
        # Always cancel() before close(); close() alone only frees the local handle.
        subscription.cancel()
        subscription.close()
        peer.sync.stop()
    # snippet:end python-sync-subscription


async def test_sample_store_crud(peer: Ditto) -> None:
    # snippet:start python-store-crud
    with await peer.store.execute(
        "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
        {"car": {"_id": "car1", "make": "Toyota", "mileage": 120}},
    ) as inserted:
        commit_id = inserted.commit_id
        mutated_ids = [doc_id.string for doc_id in inserted.mutated_document_ids()]

    with await peer.store.execute(
        "SELECT * FROM cars WHERE mileage >= :min",
        {"min": 100},
    ) as result:
        cars = [item.value for item in result]
    # snippet:end python-store-crud
    assert commit_id is not None
    assert mutated_ids == ["car1"]
    assert len(cars) == 1 and cars[0]["make"] == "Toyota"


async def test_sample_store_transaction(peer: Ditto) -> None:
    # snippet:start python-store-transaction
    async def transfer(tx: Transaction) -> str:
        # Use tx.execute(...), NEVER peer.store.execute(...), inside a transaction scope.
        with await tx.execute(
            "INSERT INTO accounts DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
            {"doc": {"_id": "acct-1", "balance": 100}},
        ):
            pass
        with await tx.execute("SELECT * FROM accounts WHERE _id = :id", {"id": "acct-1"}) as res:
            return str(res[0].value["balance"])

    balance = await peer.store.transaction(transfer, hint="seed-account")

    async def abort_example(tx: Transaction) -> TransactionCompletionAction:
        with await tx.execute(
            "UPDATE accounts SET balance = 0 WHERE _id = :id", {"id": "acct-1"}
        ):
            pass
        return TransactionCompletionAction.ROLLBACK

    outcome = await peer.store.transaction(abort_example)
    # snippet:end python-store-transaction
    assert balance == "100"
    assert outcome == TransactionCompletionAction.ROLLBACK


async def test_sample_store_index(peer: Ditto) -> None:
    # snippet:start python-store-index
    with await peer.store.execute("CREATE INDEX IF NOT EXISTS idx_cars_make ON cars (make)"):
        pass
    with await peer.store.execute("EXPLAIN SELECT * FROM cars WHERE make = 'Toyota'") as plan:
        plan_rows = [item.value for item in plan]
    with await peer.store.execute("DROP INDEX IF EXISTS idx_cars_make ON cars"):
        pass
    # snippet:end python-store-index
    assert len(plan_rows) >= 1


async def test_sample_store_evict(peer: Ditto) -> None:
    with await peer.store.execute(
        "INSERT INTO logs DOCUMENTS (:doc)",
        {"doc": {"_id": "old-1", "archived": True}},
    ):
        pass
    # snippet:start python-store-evict
    # Cancel any overlapping sync subscription first so peers do not immediately re-sync it.
    with await peer.store.execute("EVICT FROM logs WHERE archived = true"):
        pass
    # snippet:end python-store-evict
    with await peer.store.execute("SELECT * FROM logs WHERE _id = 'old-1'") as res:
        assert len(res) == 0


async def test_sample_observer_basic(peer: Ditto) -> None:
    # snippet:start python-observer-basic
    updates: asyncio.Queue[list[dict[str, Any]]] = asyncio.Queue()

    def on_change(result: QueryResult) -> None:
        with result:
            updates.put_nowait([item.value for item in result])

    observer = peer.store.register_observer("SELECT * FROM tasks", on_change)
    try:
        initial = await asyncio.wait_for(updates.get(), timeout=5.0)
        with await peer.store.execute(
            "INSERT INTO tasks DOCUMENTS (:task)",
            {"task": {"_id": "t1", "title": "Ship Python SDK skill"}},
        ):
            pass
        latest = await asyncio.wait_for(updates.get(), timeout=5.0)
    finally:
        observer.cancel()
        observer.close()
    # snippet:end python-observer-basic
    assert initial == []
    assert len(latest) == 1


async def test_sample_observer_signal_next(peer: Ditto) -> None:
    # snippet:start python-observer-signal-next
    delivered: asyncio.Queue[int] = asyncio.Queue()

    async def on_change(result: QueryResult, signal_next: Any) -> None:
        try:
            with result:
                await delivered.put(len(result))
        finally:
            # Always signal_next() on every exit path, or delivery pauses forever.
            signal_next()

    observer = peer.store.register_observer_with_signal_next("SELECT * FROM events", on_change)
    try:
        assert await asyncio.wait_for(delivered.get(), timeout=5.0) == 0
        with await peer.store.execute("INSERT INTO events DOCUMENTS ({'_id': 'e1'})"):
            pass
        assert await asyncio.wait_for(delivered.get(), timeout=5.0) == 1
    finally:
        observer.cancel()
        observer.close()
    # snippet:end python-observer-signal-next


async def test_sample_observer_differ(peer: Ditto) -> None:
    # snippet:start python-observer-differ
    with Differ() as differ:
        with await peer.store.execute("INSERT INTO notes DOCUMENTS ({'_id': 'n1', 'text': 'a'})"):
            pass
        with await peer.store.execute("SELECT * FROM notes ORDER BY _id") as first:
            first_diff = differ.diff(first)  # First call: every item is an insertion.
        with await peer.store.execute("UPDATE notes SET text = 'b' WHERE _id = 'n1'"):
            pass
        with await peer.store.execute("SELECT * FROM notes ORDER BY _id") as second:
            second_diff = differ.diff(second)
    # snippet:end python-observer-differ
    assert first_diff.insertions == frozenset({0})
    assert second_diff.updates == frozenset({0})


async def test_sample_attachment_create_read_and_fetch(peer: Ditto, tmp_path: Path) -> None:
    source_path = tmp_path / "photo.bin"
    source_path.write_bytes(b"binary-payload")
    # snippet:start python-attachment-create-read
    with await peer.store.new_attachment(
        str(source_path), {"content-type": "application/octet-stream"}
    ) as attachment:
        with await peer.store.execute(
            "INSERT INTO COLLECTION photos (image ATTACHMENT) DOCUMENTS (:doc)",
            {"doc": {"_id": "p1", "image": attachment}},
        ):
            pass
        raw = await attachment.data()
    # snippet:end python-attachment-create-read
    assert raw == b"binary-payload"

    with await peer.store.execute(
        "SELECT * FROM COLLECTION photos (image ATTACHMENT) WHERE _id = 'p1'"
    ) as res:
        token = res[0].value["image"]

    # snippet:start python-attachment-fetch
    fetched: asyncio.Future[bytes] = asyncio.get_running_loop().create_future()

    async def on_event(event: AttachmentFetchEvent) -> None:
        if isinstance(event, AttachmentFetchProgress):
            _ = (event.downloaded_bytes, event.total_bytes)
        elif isinstance(event, AttachmentFetchCompleted) and not fetched.done():
            with event.attachment:
                fetched.set_result(await event.attachment.data())

    fetcher = peer.store.fetch_attachment(token, on_event)
    try:
        data = await asyncio.wait_for(fetched, timeout=5.0)
    finally:
        fetcher.stop()
    # snippet:end python-attachment-fetch
    assert data == b"binary-payload"


async def test_sample_presence_observe(peer: Ditto) -> None:
    # snippet:start python-presence-observe
    peer.presence.set_peer_metadata({"service": "gateway"})
    snapshot = peer.presence.graph
    local_key = snapshot.local_peer.peer_key

    def on_presence(graph: PresenceGraph) -> None:
        _ = len(graph.remote_peers)

    # Retain the PresenceObserver strongly; Presence holds only a weak reference.
    observer = peer.presence.register_observer(on_presence)
    try:
        assert local_key != ""
    finally:
        observer.close()
    # snippet:end python-presence-observe


async def test_sample_observability_logging_and_disk(peer: Ditto, tmp_path: Path) -> None:
    export_file = str(tmp_path / "export.jsonl.gz")
    # snippet:start python-observability-logging-disk
    DittoLogger.minimum_log_level = LogLevel.INFO
    DittoLogger.log(LogLevel.INFO, "service started")

    root_bytes = peer.disk_usage.item.size_in_bytes
    seen_usage: asyncio.Event = asyncio.Event()

    def on_disk_usage(_item: DiskUsageItem) -> None:
        seen_usage.set()

    with peer.disk_usage.observe(on_disk_usage):
        await asyncio.wait_for(seen_usage.wait(), timeout=5.0)

    peer.small_peer_info.is_enabled = True
    peer.small_peer_info.metadata = {"role": "edge-worker"}

    bytes_written = await DittoLogger.export_to_file(export_file)
    # snippet:end python-observability-logging-disk
    assert root_bytes >= 0
    assert bytes_written > 0


async def test_sample_errors_handling(peer: Ditto, tmp_path: Path, database_id: str) -> None:
    # snippet:start python-errors-handling
    try:
        await peer.store.execute("INVALID DQL SYNTAX")
    except DittoQueryInvalidError as err:
        query_error_text = str(err)
    except DittoStoreError:
        query_error_text = "other store error"
    except DittoError:
        query_error_text = "other ditto error"

    try:
        duplicate_cfg = DittoConfig(
            database_id=database_id,
            connect=DittoConfigConnect.small_peers_only(),
            persistence_directory=peer.absolute_persistence_directory,
        )
        async with Ditto.open(duplicate_cfg):
            pass
    except DittoPersistenceDirectoryLockedError as err:
        locked_error_text = str(err)
    # snippet:end python-errors-handling
    assert query_error_text
    assert locked_error_text


async def test_sample_testing_two_peer(
    tmp_path: Path, offline_license: str, database_id: str
) -> None:
    port = _free_port()
    # snippet:start python-testing-two-peer
    cfg_a = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=str(tmp_path / "a"),
    )
    cfg_b = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=str(tmp_path / "b"),
    )

    async with Ditto.open(cfg_a) as peer_a, Ditto.open(cfg_b) as peer_b:
        peer_a.set_offline_only_license_token(offline_license)
        peer_b.set_offline_only_license_token(offline_license)

        def listener(cfg: TransportConfig) -> None:
            cfg.peer_to_peer.lan.enabled = False
            cfg.peer_to_peer.bluetooth_le.enabled = False
            cfg.peer_to_peer.awdl.enabled = False
            cfg.listen.tcp.enabled = True
            cfg.listen.tcp.interface_ip = "127.0.0.1"
            cfg.listen.tcp.port = port

        def client(cfg: TransportConfig) -> None:
            cfg.peer_to_peer.lan.enabled = False
            cfg.peer_to_peer.bluetooth_le.enabled = False
            cfg.peer_to_peer.awdl.enabled = False
            cfg.connect.tcp_servers.add(f"127.0.0.1:{port}")
            cfg.connect.retry_interval = timedelta(milliseconds=250)

        peer_a.update_transport_config(listener)
        peer_b.update_transport_config(client)
        peer_a.presence.connection_request_handler = (
            lambda _req: ConnectionRequestAuthorization.ALLOW
        )

        arrived: asyncio.Queue[str] = asyncio.Queue()

        def on_b(result: QueryResult) -> None:
            with result:
                for item in result:
                    arrived.put_nowait(item.value["_id"])

        sub_a = peer_a.sync.register_subscription("SELECT * FROM ping")
        sub_b = peer_b.sync.register_subscription("SELECT * FROM ping")
        obs_b = peer_b.store.register_observer("SELECT * FROM ping", on_b)
        try:
            peer_a.sync.start()
            peer_b.sync.start()
            with await peer_a.store.execute("INSERT INTO ping DOCUMENTS ({'_id': 'p1'})"):
                pass
            assert await asyncio.wait_for(arrived.get(), timeout=15.0) == "p1"
        finally:
            obs_b.cancel()
            obs_b.close()
            sub_a.cancel()
            sub_a.close()
            sub_b.cancel()
            sub_b.close()
    # snippet:end python-testing-two-peer
