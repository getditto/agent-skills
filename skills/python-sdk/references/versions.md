# Versions and migration — Ditto Python SDK

This file is the **single source of truth** for version claims, package coordinates,
platform minimums, and preview-to-preview deltas in `python-sdk`. Any inline version tag
elsewhere in the skill agrees with this file.

## Contents

- [Supported versions and package coordinates](#supported-versions-and-package-coordinates)
- [Capability availability matrix](#capability-availability-matrix)
- [CAP-19 v4 to v5 migration, API and on-disk store](#cap-19-v4-to-v5-migration-api-and-on-disk-store)
- [Upgrading from 5.2.0.dev0 to 5.4.0-preview.1](#upgrading-from-520dev0-to-540-preview1)

## Supported versions and package coordinates

PyPI distribution: **`dittolive-ditto`** (import module: **`ditto`**). Requires
`--pre` / `--prerelease=allow` while in Public Preview. Supports **5.2.0 and 5.4.0**
(Public Preview).

| Ditto SDK | PyPI / PEP 440 version | Verification | Status |
|---|---|---|---|
| **5.4.0** | `5.4.0-preview.1` (source tag `sdk-release-5.4.0-preview.1`, commit `b0562f8ab19147171a3ccd50ca6d9a419fe1cbb1`) | Source-verified (`sdks/python/src/ditto/*.py`) | **Knowledge baseline** — wheel not yet published to PyPI |
| **5.2.0** | `5.2.0.dev0` (Core `5.2.0-dev`) | Executed locally (macOS ARM64) & CI (Linux x86_64) | Published PyPI Public Preview wheel |
| **4.14.x** | — | N/A | Does not exist — Python SDK is v5-only |

### Platform and Python minimums

| Requirement | Supported | Notes |
|---|---|---|
| Python | **3.10 – 3.13** | `requires-python = ">=3.10"`; Python 3.9 and earlier unsupported |
| Linux | x86_64, ARM64 (`aarch64`) | `manylinux_2_35` — requires **glibc 2.35+** (Ubuntu 22.04+, Debian 12+) |
| macOS | ARM64 (Apple Silicon) | **macOS 12+**; no Intel (`x86_64`) wheel |
| Windows | Not published | No wheel in Public Preview; no `sdist` on PyPI |

### PEP 440 ↔ Ditto SemVer mapping

`sdks/python/tools/version.py` maps synchronized Ditto SemVer tags to PEP 440 wheel
versions: `X.Y.Z` → `X.Y.Z`, `X.Y.Z-alpha.N` → `X.Y.ZaN`, `X.Y.Z-beta.N` → `X.Y.ZbN`,
`X.Y.Z-rc.N` → `X.Y.ZrcN`, and `X.Y.Z-dev[.N]` → `X.Y.Z.devN` (note: `"preview"` is not
a PEP 440 label). At runtime, `ditto.__version__` is the PEP 440 package version while
`Ditto.version()` returns Ditto Core's SemVer string.

## Capability availability matrix

| Feature | `5.2.0.dev0` (PyPI wheel) | `5.4.0-preview.1` (source baseline) | Failure mode on `5.2.0.dev0` |
|---|---|---|---|
| Core v5 API (`Ditto.open`, `store`, `sync`, `auth`, `presence`, `attachments`, `Differ`, `DiskUsage`, `SmallPeerInfo`, `DittoLogger`) | ✓ (executed) | ✓ (source) | — |
| `DittoEncryptionKey` & `DittoConfig(…, encryption_key=…)` & `peer.encrypted` | ✗ | ✓ (source) | `ImportError: cannot import name 'DittoEncryptionKey'` / `TypeError: unexpected keyword argument 'encryption_key'` |
| `Ditto.delete_store(...)` | ✗ | ✓ (source) | `AttributeError: type object 'Ditto' has no attribute 'delete_store'` |
| Graduated `MulticastConfig` / `peer_to_peer.multicast` | ✗ (use `MulticastBetaConfig` / `multicast_beta`) | ✓ (source) | `ImportError: cannot import name 'MulticastConfig'` / `AttributeError` |
| `DittoAuthenticationError.failure_code` (`DittoAuthenticationLoginFailureCode`) & native async FFI `auth.login()` | ✗ (`client_info_json` already present) | ✓ (source) | `ImportError` / `AttributeError: 'DittoAuthenticationError' object has no attribute 'failure_code'` |
| `set_offline_only_license_token(...)` called on a `server(...)` peer | Raises `DittoError` | No-op with logged warning (source) | `DittoError: <activation> Activation ... is unnecessary for the active identity type (OnlineWithAuthentication)` |
| `await peer.store.is_attachment_available_locally(token)` | ✗ | ✓ (source) | `AttributeError: 'Store' object has no attribute 'is_attachment_available_locally'` |
| `store.execute()` native async FFI (no executor thread held) | ✗ (runs via `run_in_executor`) | ✓ (source) | Works, but occupies a default thread-pool worker per concurrent query |
| Encrypted attachment file-API guard (`open_stream`/`copy_to_path` → `DittoAttachmentError`) | N/A | ✓ (source) | N/A (encryption unavailable on `5.2.0.dev0`) |
| Subscription priorities, sync-status observers, transport-condition observers, Data Streams, support bundles | ✗ | ✗ | Not exposed in Python yet |

## CAP-19 v4 to v5 migration, API and on-disk store

**Support: `no`.** The Ditto Python SDK was introduced on the v5 architecture (Public
Preview) and has **never had a v4 release**, no legacy collection API, and no v4 on-disk
persistence directory format (`sdks/python/src/ditto/config.py` at
`sdk-release-5.4.0-preview.1` explicitly omits `legacy_persistence_directory` for this
reason).

- **Do not emit v4 shapes** from other Ditto SDKs (`Ditto(identity)`, `DittoIdentity`,
  `startSync()`, `disableSyncWithV3()`, `store.collection(...)`). None of them exist in
  Python.
- **On-disk store:** Default persistence directory is `{root}/ditto-{database_id.lower()}`.
  Never copy or point a Python v5 store at a v4 persistence directory created by another
  SDK without verifying Core's cross-version migration rules for that SDK.

## Upgrading from `5.2.0.dev0` to `5.4.0-preview.1`

When migrating a project from the `5.2.0.dev0` PyPI preview wheel to a `5.4.0` wheel:

- Rename `MulticastBetaConfig` → `MulticastConfig` and
  `cfg.peer_to_peer.multicast_beta` → `cfg.peer_to_peer.multicast`.
- Handle `DittoAuthenticationError.failure_code` (`CREDENTIALS_REJECTED` vs
  `RETRYABLE_OR_UNKNOWN`) instead of retrying all login errors indiscriminately.
- If enabling `DittoEncryptionKey`, switch attachment reads from `open_stream()` /
  `copy_to_path()` to `await attachment.data()`.
- Replace ad-hoc directory deletion with `await Ditto.delete_store(...)` when resetting
  closed local stores.
- If matching fork-error messages in tests, match `"after fork"` rather than the full
  sentence (wording refined slightly between `5.2.0.dev0` and `5.4.0-preview.1`).
