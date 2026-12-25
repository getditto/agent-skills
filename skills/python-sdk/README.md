# Ditto Python SDK Skill

## Contents

- [Scope](#scope)
- [Supported versions](#supported-versions)
- [Capability map](#capability-map)
- [Verification](#verification)
- [Installation](#installation)
- [Maintenance](#maintenance)

Agent skill for writing and reviewing Ditto **Python** SDK (`dittolive-ditto`, imported
as `ditto`) code.

## Scope

Covers the asyncio-native Ditto Python SDK (`dittolive-ditto`) on Linux (x86_64 and
ARM64, glibc 2.35+) and macOS (12+, Apple Silicon), Python 3.10–3.13: installation and
packaging, connecting, authentication, lifecycle, transports, sync subscriptions, DQL
execution, transactions, indexing, observers and `Differ`, attachments, presence,
observability, error handling, eviction, encryption at rest (5.4.0), fork safety, and
testing. Structured against the twenty capability IDs of the repository's SDK skill
specification.

Deliberately **out of scope** — these have their own skills:

- DQL syntax and semantics → `write-dql`
- CRDT type selection and document structure → `data-modeling`
- Subscription semantics and mesh propagation → `sync-subscriptions`
- Transport strategy and mesh formation → `ditto-mesh-networking`
- Data Streams design → `data-streams` (not yet exposed in the Python SDK)

## Supported versions

The Python SDK is a **v5-only Public Preview** release (no v4 artifact exists). For new
projects, check PyPI for the latest compatible release; **`5.4.0-preview.1` is this
skill's source baseline** while **`5.2.0.dev0` is the published PyPI preview wheel**
verified at runtime.

| Ditto SDK | PyPI package version | Status |
|---|---|---|
| 5.4.0 | `5.4.0-preview.1` (source tag `sdk-release-5.4.0-preview.1`) | Baseline — verified from SDK source; wheel not yet published to PyPI |
| 5.2.0 | `5.2.0.dev0` (Core `5.2.0-dev`) | Published PyPI preview wheel — executed |
| 4.14.x | — | Never existed (Python SDK was introduced on v5) |

## Capability map

**Targets vocabulary for this SDK:** `linux | macos | all`. `all` means both published
preview wheel platforms (Linux x86_64/ARM64 glibc 2.35+ and macOS 12+ Apple Silicon).
Local execution ran on macOS ARM64; Linux x86_64 is covered by the `python-skill-tests.yml`
CI workflow.

| ID | Capability | Support | Evidence | Targets |
|----|-----------|---------|----------|---------|
| CAP-01 | Prerequisites, toolchain, package install | yes | executed | all |
| CAP-02 | Platform permissions, entitlements, build config | partial | source | all |
| CAP-03 | Connecting: config, opening, persistence directory | yes | executed | all |
| CAP-04 | Authentication and identity | yes | executed | all |
| CAP-05 | Lifecycle: start/stop sync, shutdown, ownership | yes | executed | all |
| CAP-06 | Customizing transports | partial | executed | all |
| CAP-07 | Sync subscriptions and sync scopes | partial | executed | all |
| CAP-08 | Querying the store: executing DQL | yes | executed | all |
| CAP-09 | Transactions | yes | executed | all |
| CAP-10 | Indexing | yes | executed | all |
| CAP-11 | Observers, diffing and back-pressure | yes | executed | all |
| CAP-12 | Attachments | yes | executed | all |
| CAP-13 | Presence graph and connection requests | yes | executed | all |
| CAP-14 | Sync status and local commit tracking | partial | executed | all |
| CAP-15 | Logging, diagnostics and stats | partial | executed | all |
| CAP-16 | Error handling | yes | executed | all |
| CAP-17 | Device storage management and eviction | yes | executed | all |
| CAP-18 | Testing | yes | executed | all |
| CAP-19 | v4 to v5 migration, API and on-disk store | no | source | all |
| CAP-20 | Preview and platform-specific APIs | preview | source | all |

Rows that are not `Support: yes` or whose `Evidence` is `source`:

- **CAP-02 `partial` (`source`)** — Python runs as a Linux/macOS server or CLI process
  with no mobile manifest, plist or entitlement bundle model; Linux BLE requires BlueZ
  and D-Bus permissions and Windows wheels are not published in Public Preview. Verified
  from `sdks/python/src/ditto/_ffi/loader.py` at `sdk-release-5.4.0-preview.1` and
  <https://docs.ditto.live/sdk/latest/compatibility/python> ([`references/setup.md`](references/setup.md)).
- **CAP-06 `partial`** — `TransportConfig`, `update_transport_config`, P2P radios,
  TCP/HTTP listeners, explicit connects, and `sync_group`/`routing_hint` are exposed and
  executed on `5.2.0.dev0`; graduated `MulticastConfig` is source-verified at
  `sdk-release-5.4.0-preview.1` (`sdks/python/src/ditto/transport_config.py`); a
  transport-condition observer API is not exposed in Python
  (`sdks/python/src/ditto/__init__.py` at `sdk-release-5.4.0-preview.1`)
  ([`references/transports.md`](references/transports.md)).
- **CAP-07 `partial`** — `sync.register_subscription`, `sync.subscriptions`,
  `ALTER SYSTEM` sync scopes and `DittoConfig.system_parameters` are exposed and
  executed; subscription priorities are not yet exposed on `Sync.register_subscription`
  (`sdks/python/src/ditto/sync.py` at `sdk-release-5.4.0-preview.1`)
  ([`references/sync.md`](references/sync.md)).
- **CAP-14 `partial`** — local commit tracking via `QueryResult.commit_id` is exposed
  and executed; dedicated sync-status and cloud-sync-status observer APIs are not yet
  exposed in Python (`sdks/python/src/ditto/sync.py` at `sdk-release-5.4.0-preview.1`)
  ([`references/sync.md`](references/sync.md)).
- **CAP-15 `partial`** — `DittoLogger`, `peer.disk_usage`, `peer.store.disk_usage` and
  `peer.small_peer_info` are exposed and executed; support-bundle export is not yet
  exposed in Python (`sdks/python/src/ditto/__init__.py` at `sdk-release-5.4.0-preview.1`)
  ([`references/observability.md`](references/observability.md)).
- **CAP-19 `no` (`source`)** — there is no v4 Python SDK release or v4 on-disk store
  format to migrate from (`sdks/python/src/ditto/config.py` at
  `sdk-release-5.4.0-preview.1` explicitly omits `legacy_persistence_directory` for this
  reason). Nearest guidance: [`references/versions.md`](references/versions.md) documents
  the preview delta between PyPI `5.2.0.dev0` and `5.4.0-preview.1`.
- **CAP-20 `preview` (`source`)** — the entire `dittolive-ditto` Python SDK is in
  **Public Preview** (opt-in via `pip install --pre dittolive-ditto` /
  `uv add --prerelease=allow dittolive-ditto`, introduced in v5; API may change before
  GA). `5.4.0-preview.1` adds encryption at rest (`sdks/python/src/ditto/encryption_key.py`),
  `Ditto.delete_store` (`sdks/python/src/ditto/ditto.py`), graduated `MulticastConfig`
  (`sdks/python/src/ditto/transport_config.py`), `is_attachment_available_locally`
  (`sdks/python/src/ditto/store.py`) and classified login failures
  (`sdks/python/src/ditto/auth.py`) at `sdk-release-5.4.0-preview.1`. Data Streams is not
  yet exposed in Python ([`references/preview.md`](references/preview.md)).

## Verification

**Executed against:** `dittolive-ditto==5.2.0.dev0` (linked Core `5.2.0-dev`) on Python
3.12 (macOS ARM64 locally; Ubuntu 24.04 x86_64 in CI). Ran `tests/python-sdk/minimal_app/main.py`
and the full `pytest` probe + reference-sample suite covering opening, directory locking,
server `expiration_handler` gate, DQL CRUD, duplicate-ID `DittoError`, transactions
(`COMMIT`/`ROLLBACK`/read-only), indexes/`EXPLAIN`/`ADVISE`/`EVICT`, observers,
`close()`-without-`cancel()` behavior, `signal_next` coalescing, observer exception
survival, `Differ`, attachments, `TransportConfig`, two-peer localhost TCP sync +
presence + `connection_request_handler`, logging/gzipped export/disk usage/`SmallPeerInfo`,
and `os.fork()` rejection.

**Verified from source:** `sdks/python/src/ditto/*.py` at tag
`sdk-release-5.4.0-preview.1` (commit `b0562f8ab19147171a3ccd50ca6d9a419fe1cbb1`), plus
official docs at <https://docs.ditto.live/sdk/latest/install-guides/python>,
<https://docs.ditto.live/sdk/latest/compatibility/python>, and
<https://docs.ditto.live/sdk/latest/quickstarts/python>.

**Not verified:**

- **5.4.0-preview.1 wheel runtime execution** — `sdk-release-5.4.0-preview.1` had not yet
  published Python wheels to PyPI (PyPI serves `5.2.0.dev0`); 5.4.0-only APIs
  (`DittoEncryptionKey`, `Ditto.delete_store`, `MulticastConfig`,
  `is_attachment_available_locally`, `DittoAuthenticationLoginFailureCode`) are verified
  from `sdk-release-5.4.0-preview.1` source and wired as conditional tests in
  `tests/python-sdk/tests/test_probes.py` that will execute automatically once the 5.4.0
  wheel publishes.
- **Live Ditto Server authentication** — `Authenticator.login` against a remote Ditto
  Server was not run in the offline harness.
- **Physical radio transports** — BLE, AWDL and LAN mDNS across separate physical hosts
  were not exercised; two-peer sync was verified over localhost TCP.

**Last verified:** 2026-12-23.

## Installation

```text
# Claude Code
/plugin marketplace add getditto/agent-skills
/plugin install ditto-python@ditto-plugins
```

For Codex, Cursor, Copilot CLI, Antigravity CLI, Gemini CLI, OpenCode and standalone
offline packages, see `docs/install-python.md` in the repository.

## Maintenance

When a new `dittolive-ditto` wheel ships on PyPI (especially `5.4.0` preview / GA):

1. Bump `tests/python-sdk/pyproject.toml` and run `tests/python-sdk/scripts/run-tests.sh`
   so the conditional 5.4.0+ tests execute against the real wheel.
2. Update `references/versions.md` first — it is the single source of truth for version
   claims — and re-sync `examples/minimal-app.md` transcript and `README.md` Verification.
3. Re-check `CAP-06`, `CAP-07`, `CAP-14`, `CAP-15` and `CAP-20` in case newly exposed
   APIs (subscription priorities, sync status, Data Streams, support bundles) land.
