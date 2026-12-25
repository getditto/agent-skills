"""Shared fixtures and .env loader for the Python SDK skill harness."""

from __future__ import annotations

import os
from collections.abc import AsyncIterator
from pathlib import Path

import pytest
import pytest_asyncio

from ditto import Ditto, DittoConfig, DittoConfigConnect


def _load_repo_dotenv() -> None:
    """Load repo-root .env without overriding already-set environment variables."""
    repo_root = Path(__file__).resolve().parents[3]
    env_file = repo_root / ".env"
    if not env_file.is_file():
        return
    for raw_line in env_file.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, _, value = line.partition("=")
        key = key.strip()
        value = value.strip().strip('"').strip("'")
        if key and value and key not in os.environ:
            os.environ[key] = value


_load_repo_dotenv()


@pytest.fixture(scope="session")
def offline_license() -> str:
    token = os.environ.get("DITTO_OFFLINE_LICENSE") or os.environ.get("DITTO_PLAYGROUND_TOKEN")
    if not token:
        pytest.fail(
            "DITTO_OFFLINE_LICENSE is not set. Copy .env-sample to .env and populate it, "
            "or export DITTO_OFFLINE_LICENSE in your shell."
        )
    return token


@pytest.fixture(scope="session")
def database_id() -> str:
    return os.environ.get("DITTO_DATABASE_ID") or DittoConfig.DEFAULT_DATABASE_ID


@pytest_asyncio.fixture
async def peer(
    tmp_path: Path, offline_license: str, database_id: str
) -> AsyncIterator[Ditto]:
    config = DittoConfig(
        database_id=database_id,
        connect=DittoConfigConnect.small_peers_only(),
        persistence_directory=str(tmp_path / "peer"),
    )
    async with Ditto.open(config) as instance:
        instance.set_offline_only_license_token(offline_license)
        yield instance
