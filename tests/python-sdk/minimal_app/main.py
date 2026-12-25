# Normative minimal Ditto Python SDK app; published into
# skills/python-sdk/examples/minimal-app.md by scripts/sync-snippets.py.
# snippet:start python-minimal-app
from __future__ import annotations

import asyncio
import os
from typing import Any

from ditto import Ditto, DittoConfig, DittoConfigConnect, QueryResult, Transaction


async def main() -> None:
    license_token = os.environ.get("DITTO_OFFLINE_LICENSE")
    if not license_token:
        raise SystemExit("Set DITTO_OFFLINE_LICENSE before running.")

    config = DittoConfig(
        database_id=os.environ.get("DITTO_DATABASE_ID") or DittoConfig.DEFAULT_DATABASE_ID,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=os.environ.get("DITTO_PERSISTENCE_DIRECTORY") or "./ditto-data",
    )

    async with Ditto.open(config) as peer:
        print(f"SDK version: {Ditto.version()}")
        peer.set_offline_only_license_token(license_token)
        peer.sync.start()

        snapshots: asyncio.Queue[list[dict[str, Any]]] = asyncio.Queue()

        def on_change(result: QueryResult) -> None:
            with result:
                snapshots.put_nowait([item.value for item in result])

        subscription = peer.sync.register_subscription("SELECT * FROM cars")
        observer = peer.store.register_observer("SELECT * FROM cars", on_change)
        try:
            # Initial empty snapshot arrives on registration.
            initial = await asyncio.wait_for(snapshots.get(), timeout=5.0)
            print(f"initial: {len(initial)} car(s)")

            with await peer.store.execute(
                "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
                {"car": {"_id": "car1", "make": "Toyota", "mileage": 120}},
            ):
                pass

            after_insert = await asyncio.wait_for(snapshots.get(), timeout=5.0)
            print(f"observer: {len(after_insert)} car(s)")

            async def bump_mileage(tx: Transaction) -> None:
                with await tx.execute(
                    "UPDATE cars SET mileage = :mileage WHERE _id = :id",
                    {"mileage": 125, "id": "car1"},
                ):
                    pass

            await peer.store.transaction(bump_mileage, hint="bump-mileage")
            after_update = await asyncio.wait_for(snapshots.get(), timeout=5.0)
            car = after_update[0]
            print(f"updated: {car['_id']} {car['make']} mileage={car['mileage']}")
        finally:
            # Always cancel() before close(); close() alone does not stop delivery.
            observer.cancel()
            observer.close()
            subscription.cancel()
            subscription.close()
            peer.sync.stop()


if __name__ == "__main__":
    asyncio.run(main())
# snippet:end python-minimal-app
