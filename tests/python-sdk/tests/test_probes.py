"""Executable behavior probes verifying Ditto Python SDK runtime semantics."""

from __future__ import annotations

import asyncio
import gzip
import json
import os
import secrets
import socket
import subprocess
import sys
import threading
from datetime import timedelta
from pathlib import Path
from typing import Any

import pytest

import ditto as ditto_pkg
from ditto import (
    AttachmentFetchCompleted,
    AttachmentFetchEvent,
    AuthenticationProvider,
    ConnectionRequest,
    ConnectionRequestAuthorization,
    Differ,
    DiskUsageComponent,
    Ditto,
    DittoAlreadyExistsIOError,
    DittoAttachmentError,
    DittoAttachmentFileNotFoundError,
    DittoClosedError,
    DittoConfig,
    DittoConfigConnect,
    DittoError,
    DittoExpirationHandlerMissingError,
    DittoFailedToCreateAttachmentError,
    DittoLogger,
    DittoPersistenceDirectoryLockedError,
    DittoQueryInvalidError,
    DittoQueryNotSupportedError,
    DittoSizeLimitExceededValidationError,
    DittoStoreError,
    DittoTransactionReadOnlyError,
    DittoValidationError,
    DocumentId,
    LogLevel,
    PresenceGraph,
    QueryResult,
    Transaction,
    TransactionCompletionAction,
    TransportConfig,
)


def _free_tcp_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return int(sock.getsockname()[1])


async def test_open_persistence_directory_and_lock(tmp_path: Path, database_id: str) -> None:
    cfg = DittoConfig(database_id=database_id, connect=DittoConfigConnect.small_peers_only())
    async with Ditto.open(cfg, persistence_directory=tmp_path) as peer1:
        expected = tmp_path / f"ditto-{database_id.lower()}"
        assert Path(peer1.absolute_persistence_directory).resolve() == expected.resolve()

        # Opening a second peer on the same persistence directory raises LockedError.
        with pytest.raises(DittoPersistenceDirectoryLockedError) as exc_info:
            async with Ditto.open(cfg, persistence_directory=tmp_path):
                pass
        print(f"PROBE[dir-locked]: {type(exc_info.value).__name__}: {exc_info.value}")


async def test_server_sync_start_requires_expiration_handler(
    tmp_path: Path, database_id: str
) -> None:
    cfg = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.server("https://example.cloud.ditto.live"),
        persistence_directory=str(tmp_path / "server-peer"),
    )
    async with Ditto.open(cfg) as peer:
        assert peer.auth is not None
        assert peer.auth.expiration_handler is None
        with pytest.raises(DittoExpirationHandlerMissingError) as exc_info:
            peer.sync.start()
        print(f"PROBE[missing-exp-handler]: {type(exc_info.value).__name__}: {exc_info.value}")


async def test_store_duplicate_id_and_closed_result_errors(peer: Ditto) -> None:
    with await peer.store.execute(
        "INSERT INTO cars DOCUMENTS (:car)",
        {"car": {"_id": "dup1", "make": "Honda"}},
    ) as res:
        assert [doc_id.string for doc_id in res.mutated_document_ids()] == ["dup1"]
        assert res.commit_id is not None

    # Plain INSERT of existing _id raises DittoError (not DittoStoreError).
    with pytest.raises(DittoError) as dup_exc:
        await peer.store.execute(
            "INSERT INTO cars DOCUMENTS (:car)",
            {"car": {"_id": "dup1", "make": "Honda"}},
        )
    assert "Identifier conflict" in str(dup_exc.value)
    print(f"PROBE[duplicate-id]: {type(dup_exc.value).__name__}: {dup_exc.value}")

    # QueryResult and QueryResultItem raise DittoClosedError after close().
    result = await peer.store.execute("SELECT * FROM cars WHERE _id = 'dup1'")
    item = result[0]
    assert item.value["make"] == "Honda"
    item.dematerialize()
    assert not item.is_materialized
    assert json.loads(item.json_string())["make"] == "Honda"
    result.close()
    with pytest.raises(DittoClosedError) as closed_exc:
        _ = item.value
    print(f"PROBE[closed-item]: {type(closed_exc.value).__name__}: {closed_exc.value}")


async def test_invalid_dql_and_non_select_observer_errors(peer: Ditto) -> None:
    with pytest.raises(DittoQueryInvalidError) as invalid_exc:
        await peer.store.execute("SELEC * FROM cars")
    print(f"PROBE[invalid-dql]: {type(invalid_exc.value).__name__}: {invalid_exc.value}")

    with pytest.raises(DittoQueryNotSupportedError) as non_select_exc:
        peer.store.register_observer(
            "INSERT INTO cars DOCUMENTS (:car)",
            {"car": {"_id": "x"}},
            lambda r: r.close(),
        )
    print(f"PROBE[non-select-observer]: {type(non_select_exc.value).__name__}: {non_select_exc.value}")


async def test_observer_close_without_cancel_keeps_delivering(peer: Ditto) -> None:
    events: asyncio.Queue[int] = asyncio.Queue()

    def on_change(result: QueryResult) -> None:
        with result:
            events.put_nowait(len(result))

    observer = peer.store.register_observer("SELECT * FROM cars", on_change)
    assert await asyncio.wait_for(events.get(), timeout=5.0) == 0

    # Calling close() WITHOUT cancel() releases only the Python handle; native keeps delivering!
    observer.close()
    with await peer.store.execute(
        "INSERT INTO cars DOCUMENTS (:car)",
        {"car": {"_id": "still-observed", "make": "Ford"}},
    ):
        pass
    assert await asyncio.wait_for(events.get(), timeout=5.0) == 1

    # Recover and cancel the leaked registration through peer.store.observers.
    active = peer.store.observers
    assert len(active) == 1
    for handle in active:
        handle.cancel()
        handle.close()
    assert len(peer.store.observers) == 0


async def test_subscription_close_without_cancel_keeps_active(peer: Ditto) -> None:
    sub = peer.sync.register_subscription("SELECT * FROM cars")
    assert len(peer.sync.subscriptions) == 1
    sub.close()
    # Still active in Core!
    assert len(peer.sync.subscriptions) == 1
    for handle in peer.sync.subscriptions:
        handle.cancel()
        handle.close()
    assert len(peer.sync.subscriptions) == 0


async def test_observer_signal_next_coalescing_and_exception_survival(peer: Ditto) -> None:
    # 1. Manual signal_next pauses delivery until signalled and coalesces intermediate writes.
    gate: list[Any] = []
    delivered: asyncio.Queue[int] = asyncio.Queue()

    def on_change(result: QueryResult, signal_next: Any) -> None:
        with result:
            delivered.put_nowait(len(result))
        gate.append(signal_next)

    obs = peer.store.register_observer_with_signal_next("SELECT * FROM items", on_change)
    try:
        assert await asyncio.wait_for(delivered.get(), timeout=5.0) == 0
        # Perform two writes before calling signal_next — handler must NOT be invoked yet.
        with await peer.store.execute("INSERT INTO items DOCUMENTS ({'_id': 'i1'})"):
            pass
        with await peer.store.execute("INSERT INTO items DOCUMENTS ({'_id': 'i2'})"):
            pass
        with pytest.raises(asyncio.TimeoutError):
            await asyncio.wait_for(delivered.get(), timeout=0.3)

        # Signal next -> receives coalesced snapshot with 2 items.
        gate.pop()()
        assert await asyncio.wait_for(delivered.get(), timeout=5.0) == 2
        gate.pop()()
    finally:
        obs.cancel()
        obs.close()

    # 2. An exception inside an observer handler is logged and does NOT kill the observer.
    seen: asyncio.Queue[int] = asyncio.Queue()
    first = True

    def flaky(result: QueryResult) -> None:
        nonlocal first
        with result:
            count = len(result)
        if first:
            first = False
            raise RuntimeError("intentional observer failure")
        seen.put_nowait(count)

    obs2 = peer.store.register_observer("SELECT * FROM items", flaky)
    try:
        await asyncio.sleep(0.1)
        with await peer.store.execute("INSERT INTO items DOCUMENTS ({'_id': 'i3'})"):
            pass
        assert await asyncio.wait_for(seen.get(), timeout=5.0) == 3
    finally:
        obs2.cancel()
        obs2.close()


async def test_transactions_commit_rollback_and_readonly(peer: Ditto) -> None:
    # Commit via ordinary return value.
    async def write_tx(tx: Transaction) -> str:
        assert not tx.info.is_read_only
        assert tx.info.hint == "write-one"
        with await tx.execute("INSERT INTO tx_docs DOCUMENTS ({'_id': 'a', 'v': 1})"):
            pass
        return "committed"

    assert await peer.store.transaction(write_tx, hint="write-one") == "committed"

    # Explicit ROLLBACK via TransactionCompletionAction.
    async def rollback_tx(tx: Transaction) -> TransactionCompletionAction:
        with await tx.execute("INSERT INTO tx_docs DOCUMENTS ({'_id': 'b', 'v': 2})"):
            pass
        return TransactionCompletionAction.ROLLBACK

    outcome = await peer.store.transaction(rollback_tx)
    assert outcome == TransactionCompletionAction.ROLLBACK

    # Exception rolls back automatically.
    async def failing_tx(tx: Transaction) -> None:
        with await tx.execute("INSERT INTO tx_docs DOCUMENTS ({'_id': 'c', 'v': 3})"):
            pass
        raise ValueError("abort")

    with pytest.raises(ValueError, match="abort"):
        await peer.store.transaction(failing_tx)

    # Read-only transaction rejects mutations with DittoTransactionReadOnlyError.
    async def ro_tx(tx: Transaction) -> None:
        assert tx.info.is_read_only
        await tx.execute("INSERT INTO tx_docs DOCUMENTS ({'_id': 'd', 'v': 4})")

    with pytest.raises(DittoTransactionReadOnlyError) as ro_exc:
        await peer.store.transaction(ro_tx, is_read_only=True)
    print(f"PROBE[tx-readonly]: {type(ro_exc.value).__name__}: {ro_exc.value}")

    with await peer.store.execute("SELECT * FROM tx_docs") as res:
        assert [item.value["_id"] for item in res] == ["a"]


async def test_indexes_evict_and_differ(peer: Ditto) -> None:
    with await peer.store.execute("CREATE INDEX IF NOT EXISTS idx_make ON cars (make)"):
        pass
    with await peer.store.execute("EXPLAIN SELECT * FROM cars WHERE make = 'Toyota'") as exp:
        assert len(exp) >= 1
    with await peer.store.execute("ADVISE SELECT * FROM cars WHERE make = 'Toyota'") as adv:
        assert len(adv) >= 1
    with await peer.store.execute("DROP INDEX IF EXISTS idx_make ON cars"):
        pass

    with await peer.store.execute(
        "INSERT INTO cars DOCUMENTS (:car)",
        {"car": {"_id": "e1", "make": "Mazda"}},
    ):
        pass
    with await peer.store.execute("EVICT FROM cars WHERE _id = 'e1'"):
        pass
    with await peer.store.execute("SELECT * FROM cars WHERE _id = 'e1'") as after_evict:
        assert len(after_evict) == 0

    # Differ starts empty: first call reports every item as an insertion.
    with Differ(identity_key_paths=("code",)) as differ:
        assert differ.identity_key_paths == ("code",)
        with await peer.store.execute("INSERT INTO wares DOCUMENTS ({'_id': 'w1', 'code': 'A', 'n': 1})"):
            pass
        with await peer.store.execute("SELECT * FROM wares ORDER BY code") as r1:
            d1 = differ.diff(r1)
            assert d1.insertions == frozenset({0})
        with await peer.store.execute("UPDATE wares SET n = 2 WHERE _id = 'w1'"):
            pass
        with await peer.store.execute("SELECT * FROM wares ORDER BY code") as r2:
            d2 = differ.diff(r2)
            assert d2.updates == frozenset({0})
            assert d2.insertions == frozenset()


async def test_attachments_and_error_hierarchy(peer: Ditto, tmp_path: Path) -> None:
    # Verify subtle hierarchy detail: DittoFailedToCreateAttachmentError subclasses DittoError directly.
    assert issubclass(DittoFailedToCreateAttachmentError, DittoError)
    assert not issubclass(DittoFailedToCreateAttachmentError, DittoAttachmentError)

    with pytest.raises(DittoAttachmentFileNotFoundError):
        await peer.store.new_attachment(str(tmp_path / "missing.bin"))

    src = tmp_path / "hello.txt"
    payload = b"hello ditto python attachment"
    src.write_bytes(payload)

    with await peer.store.new_attachment(str(src), {"content-type": "text/plain"}) as att:
        assert att.length == len(payload)
        assert att.metadata == {"content-type": "text/plain"}
        assert await att.data() == payload

        dest = tmp_path / "copy.txt"
        await att.copy_to_path(dest)
        assert dest.read_bytes() == payload

        # Exclusive creation raises FileExistsError on existing destination.
        with pytest.raises(FileExistsError):
            await att.copy_to_path(dest)

        # Path traversal segments are rejected with DittoValidationError.
        with pytest.raises(DittoValidationError):
            await att.copy_to_path(tmp_path / "sub" / ".." / "escape.txt")

        with att.open_stream() as stream:
            assert stream.read() == payload

        with await peer.store.execute(
            "INSERT INTO COLLECTION files (blob ATTACHMENT) DOCUMENTS (:doc)",
            {"doc": {"_id": "f1", "blob": att}},
        ):
            pass

    with await peer.store.execute("SELECT * FROM COLLECTION files (blob ATTACHMENT)") as res:
        token = res[0].value["blob"]

    done: asyncio.Future[bytes] = asyncio.get_running_loop().create_future()

    async def on_event(event: AttachmentFetchEvent) -> None:
        if isinstance(event, AttachmentFetchCompleted) and not done.done():
            with event.attachment:
                done.set_result(await event.attachment.data())

    fetcher = peer.store.fetch_attachment(token, on_event)
    try:
        assert await asyncio.wait_for(done, timeout=5.0) == payload
    finally:
        fetcher.stop()


async def test_transport_config_snapshot_and_update(peer: Ditto) -> None:
    # Freshly opened peer has P2P transports enabled; bare TransportConfig() has them disabled.
    current = peer.transport_config
    assert current.peer_to_peer.lan.enabled is True
    bare = TransportConfig()
    assert bare.peer_to_peer.lan.enabled is False

    # Mutating a snapshot without writing back has NO effect on Core.
    current.peer_to_peer.bluetooth_le.enabled = False
    assert peer.transport_config.peer_to_peer.bluetooth_le.enabled is True

    # update_transport_config performs read-modify-write.
    def disable_ble(cfg: TransportConfig) -> None:
        cfg.peer_to_peer.bluetooth_le.enabled = False
        cfg.global_config.sync_group = 42
        cfg.global_config.routing_hint = 7
        cfg.listen.http.enabled = True
        cfg.listen.http.interface_ip = "127.0.0.1"
        cfg.listen.http.port = 0

    peer.update_transport_config(disable_ble)
    updated = peer.transport_config
    assert updated.peer_to_peer.bluetooth_le.enabled is False
    assert updated.global_config.sync_group == 42
    assert updated.global_config.routing_hint == 7
    assert updated.listen.http.enabled is True


async def test_sync_scopes_system_parameters_and_alter_system(
    tmp_path: Path, database_id: str
) -> None:
    cfg = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=str(tmp_path / "scopes-peer"),
        system_parameters={"USER_COLLECTION_SYNC_SCOPES": {"local_cache": "LocalPeerOnly"}},
    )
    async with Ditto.open(cfg) as scoped_peer:
        with await scoped_peer.store.execute("SHOW USER_COLLECTION_SYNC_SCOPES") as res:
            assert res[0].value["user_collection_sync_scopes"] == {
                "local_cache": "LocalPeerOnly"
            }
        with await scoped_peer.store.execute(
            "ALTER SYSTEM SET USER_COLLECTION_SYNC_SCOPES = :scopes",
            {"scopes": {"local_cache": "LocalPeerOnly", "orders": "SmallPeersOnly"}},
        ):
            pass
        with await scoped_peer.store.execute("SHOW USER_COLLECTION_SYNC_SCOPES") as res:
            assert res[0].value["user_collection_sync_scopes"] == {
                "local_cache": "LocalPeerOnly",
                "orders": "SmallPeersOnly",
            }


async def test_two_peer_tcp_sync_and_presence(
    tmp_path: Path, offline_license: str, database_id: str
) -> None:
    port = _free_tcp_port()
    cfg_a = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=str(tmp_path / "peer_a"),
    )
    cfg_b = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=str(tmp_path / "peer_b"),
    )

    async with Ditto.open(cfg_a) as peer_a, Ditto.open(cfg_b) as peer_b:
        peer_a.set_offline_only_license_token(offline_license)
        peer_b.set_offline_only_license_token(offline_license)
        peer_a.device_name = "peer-a"
        peer_b.device_name = "peer-b"
        peer_b.presence.set_peer_metadata({"role": "worker"})

        # Size limit probe on peer metadata (> 4096 bytes).
        with pytest.raises(DittoSizeLimitExceededValidationError):
            peer_a.presence.set_peer_metadata({"big": "x" * 5000})

        # Peer A listens on localhost TCP and authorizes incoming connections.
        seen_requests: list[str] = []

        def authorize(req: ConnectionRequest) -> ConnectionRequestAuthorization:
            seen_requests.append(req.peer_key)
            return ConnectionRequestAuthorization.ALLOW

        peer_a.presence.connection_request_handler = authorize

        def configure_a(cfg: TransportConfig) -> None:
            cfg.peer_to_peer.lan.enabled = False
            cfg.peer_to_peer.bluetooth_le.enabled = False
            cfg.peer_to_peer.awdl.enabled = False
            cfg.listen.tcp.enabled = True
            cfg.listen.tcp.interface_ip = "127.0.0.1"
            cfg.listen.tcp.port = port

        def configure_b(cfg: TransportConfig) -> None:
            cfg.peer_to_peer.lan.enabled = False
            cfg.peer_to_peer.bluetooth_le.enabled = False
            cfg.peer_to_peer.awdl.enabled = False
            cfg.connect.tcp_servers.add(f"127.0.0.1:{port}")
            cfg.connect.retry_interval = timedelta(milliseconds=250)

        peer_a.update_transport_config(configure_a)
        peer_b.update_transport_config(configure_b)

        remote_seen: asyncio.Event = asyncio.Event()

        def on_presence(graph: PresenceGraph) -> None:
            if graph.remote_peers:
                remote_seen.set()

        # Must retain PresenceObserver strongly — Presence holds only a weakref!
        presence_obs = peer_a.presence.register_observer(on_presence)
        synced_doc: asyncio.Queue[list[dict[str, Any]]] = asyncio.Queue()

        def on_b_cars(result: QueryResult) -> None:
            with result:
                rows = [item.value for item in result]
                if rows:
                    synced_doc.put_nowait(rows)

        sub_a = peer_a.sync.register_subscription("SELECT * FROM mesh_cars")
        sub_b = peer_b.sync.register_subscription("SELECT * FROM mesh_cars")
        obs_b = peer_b.store.register_observer("SELECT * FROM mesh_cars", on_b_cars)
        try:
            peer_a.sync.start()
            peer_b.sync.start()

            await asyncio.wait_for(remote_seen.wait(), timeout=15.0)
            assert len(seen_requests) >= 1
            assert peer_a.presence.graph.remote_peers[0].peer_metadata == {"role": "worker"}

            with await peer_a.store.execute(
                "INSERT INTO mesh_cars DOCUMENTS (:car)",
                {"car": {"_id": "m1", "make": "Rivian"}},
            ):
                pass

            rows = await asyncio.wait_for(synced_doc.get(), timeout=15.0)
            assert rows[0]["make"] == "Rivian"
        finally:
            obs_b.cancel()
            obs_b.close()
            sub_a.cancel()
            sub_a.close()
            sub_b.cancel()
            sub_b.close()
            presence_obs.close()


async def test_observability_logger_disk_usage_and_small_peer_info(
    peer: Ditto, tmp_path: Path
) -> None:
    # Disk usage snapshot & observer.
    root_usage = peer.disk_usage.item
    assert root_usage.size_in_bytes >= 0
    assert peer.store.disk_usage.component == DiskUsageComponent.STORE

    usage_seen: asyncio.Event = asyncio.Event()
    with peer.disk_usage.observe(lambda _item: usage_seen.set()):
        await asyncio.wait_for(usage_seen.wait(), timeout=5.0)

    # SmallPeerInfo metadata & 128 KB validation.
    peer.small_peer_info.is_enabled = True
    assert peer.small_peer_info.is_enabled is True
    peer.small_peer_info.metadata = {"env": "test", "node": 1}
    assert peer.small_peer_info.metadata == {"env": "test", "node": 1}
    with pytest.raises(DittoSizeLimitExceededValidationError):
        peer.small_peer_info.metadata = {"oversized": "a" * (130 * 1024)}

    # Logger controls, custom callback thread check, and gzipped export.
    loop_thread = threading.get_ident()
    callback_threads: list[int] = []
    messages: list[str] = []
    prev_level = DittoLogger.minimum_log_level
    prev_enabled = DittoLogger.is_enabled
    try:
        DittoLogger.is_enabled = True
        DittoLogger.minimum_log_level = LogLevel.INFO

        def on_log(level: LogLevel, message: str) -> None:
            callback_threads.append(threading.get_ident())
            messages.append(f"{level.name}:{message}")

        DittoLogger.custom_log_callback = on_log
        DittoLogger.log(LogLevel.INFO, "python-skill-probe-marker")
        assert any("python-skill-probe-marker" in m for m in messages)
        # Note: DittoLogger.log invokes custom_log_callback synchronously on caller/native thread.
        assert len(callback_threads) >= 1
    finally:
        DittoLogger.custom_log_callback = None
        DittoLogger.minimum_log_level = prev_level
        DittoLogger.is_enabled = prev_enabled

    export_path = tmp_path / "ditto-logs.jsonl.gz"
    written = await DittoLogger.export_to_file(str(export_path))
    assert written > 0
    with gzip.open(export_path, "rt", encoding="utf-8") as handle:
        first_line = handle.readline()
        assert first_line.strip().startswith("{")

    with pytest.raises(DittoAlreadyExistsIOError):
        await DittoLogger.export_to_file(str(export_path))
    _ = loop_thread


async def test_document_id_validation() -> None:
    doc_id = DocumentId({"region": "us", "seq": 7})
    assert doc_id.dictionary == {"region": "us", "seq": 7}
    assert DocumentId.from_cbor(doc_id.cbor) == doc_id

    with pytest.raises(DittoValidationError):
        DocumentId("x" * 300)


def test_fork_is_rejected_in_child_process(tmp_path: Path) -> None:
    if not hasattr(os, "fork"):
        pytest.skip("os.fork not available on this platform")
    script = f"""
import asyncio, os
from ditto import Ditto, DittoConfig, DittoConfigConnect, DittoClosedError

async def run():
    cfg = DittoConfig(
        database_id="00000000-0000-0000-0000-000000000000",
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory={str(tmp_path / 'fork_peer')!r},
    )
    peer = await Ditto.open(cfg)
    pid = os.fork()
    if pid == 0:
        try:
            _ = peer.activated
            os._exit(2)
        except DittoClosedError as err:
            print("FORK_ERR:" + str(err), flush=True)
            os._exit(0)
    else:
        _, status = os.waitpid(pid, 0)
        await peer.close()
        assert os.WIFEXITED(status) and os.WEXITSTATUS(status) == 0

asyncio.run(run())
"""
    proc = subprocess.run([sys.executable, "-c", script], capture_output=True, text=True, timeout=30)
    assert proc.returncode == 0, proc.stderr
    assert "after fork" in proc.stdout
    print(f"PROBE[fork]: {proc.stdout.strip()}")


@pytest.mark.skipif(
    not hasattr(ditto_pkg, "DittoEncryptionKey"),
    reason="Requires Ditto Python SDK 5.4.0+ wheel",
)
async def test_54_encryption_delete_store_and_attachment_availability(
    tmp_path: Path, offline_license: str, database_id: str
) -> None:
    key_class = ditto_pkg.DittoEncryptionKey
    key_dir = tmp_path / "encrypted"
    raw_bytes = secrets.token_bytes(32)
    with key_class.raw(raw_bytes) as key:
        cfg = DittoConfig(
            database_id=database_id,
            connect=DittoConfigConnect.small_peers_only(),
            persistence_directory=str(key_dir),
            encryption_key=key,
        )
        async with Ditto.open(cfg) as encrypted_peer:
            assert encrypted_peer.encrypted is True
            assert encrypted_peer.config.encryption_key is None
            encrypted_peer.set_offline_only_license_token(offline_license)

            src = tmp_path / "secret.bin"
            src.write_bytes(b"classified")
            with await encrypted_peer.store.new_attachment(str(src)) as att:
                assert await att.data() == b"classified"
                with pytest.raises(DittoAttachmentError):
                    att.open_stream()
                with await encrypted_peer.store.execute(
                    "INSERT INTO COLLECTION vault (f ATTACHMENT) DOCUMENTS (:d)",
                    {"d": {"_id": "v1", "f": att}},
                ):
                    pass
            with await encrypted_peer.store.execute(
                "SELECT * FROM COLLECTION vault (f ATTACHMENT)"
            ) as res:
                token = res[0].value["f"]
            assert await encrypted_peer.store.is_attachment_available_locally(token) is True

    await Ditto.delete_store(database_id, persistence_directory=key_dir)
