# Python SDK Skill Test Harness

Executable verification for `skills/python-sdk/`: runs the normative minimal app,
behavior probes, and every published reference snippet against a real `dittolive-ditto`
wheel from PyPI.

## What this runs

| Suite | File | What it verifies |
|---|---|---|
| Minimal app | `minimal_app/main.py` | Open → offline license → start sync → subscribe → observe → insert → transact → cancel/close; synced verbatim into `skills/python-sdk/examples/minimal-app.md` |
| Behavior probes | `tests/test_probes.py` | Persistence-dir locking, server `expiration_handler` gate, duplicate-ID `DittoError`, `close()`-without-`cancel()` observer/subscription behavior, `signal_next` coalescing, observer exception survival, transactions (`COMMIT`/`ROLLBACK`/read-only), indexes/`EXPLAIN`/`ADVISE`/`EVICT`, `Differ`, attachments, `TransportConfig` snapshot semantics, two-peer localhost TCP sync + presence + `connection_request_handler`, logging/disk usage/`SmallPeerInfo`, `os.fork()` rejection |
| Reference samples | `tests/test_samples.py` | Every `# snippet:start python-...` block synced into `skills/python-sdk/references/*.md` |

## SDK versions

- **Executed on PyPI wheel:** `dittolive-ditto==5.2.0.dev0` (Core `5.2.0-dev`), which is
  the currently published Public Preview wheel on PyPI (`manylinux_2_35_x86_64`,
  `manylinux_2_35_aarch64`, `macosx_12_0_arm64`).
- **5.4.0+ conditional tests:** `test_54_encryption_delete_store_and_attachment_availability`
  automatically activates once a `5.4.0` preview/GA wheel is published to PyPI or loaded
  locally via `DITTOFFI_LIB_PATH`.

## Running locally

Requires **Python 3.10–3.13** (managed automatically by `uv`) and `DITTO_OFFLINE_LICENSE`
in the repo-root `.env` or environment:

```bash
tests/python-sdk/scripts/run-tests.sh
```

Tests run **sequentially** (never with `pytest-xdist`) because Ditto Core's native
runtime and logger hold process-global state.

## Snippet synchronization

After editing `minimal_app/main.py` or `tests/test_samples.py`, regenerate the copies
inside `skills/python-sdk/`:

```bash
python3 scripts/sync-snippets.py
python3 scripts/sync-snippets.py --check
```
