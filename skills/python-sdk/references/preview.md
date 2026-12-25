# Preview and platform-specific APIs — Ditto Python SDK

Covers **CAP-20** (Public Preview status, 5.4.0-preview.1 preview features, and APIs not
yet exposed in Python).

## Contents

- [Public Preview status and opt-in](#public-preview-status-and-opt-in)
- [5.4.0-preview.1 additions](#540-preview1-additions)
- [Not yet exposed in Python](#not-yet-exposed-in-python)

## Public Preview status and opt-in

**Support: `preview`.** The entire Ditto Python SDK (`dittolive-ditto`) is in **Public
Preview** (introduced in Ditto SDK v5; API may change before a stable GA release without
backwards-compatibility guarantees).

- **Opt-in mechanism (verbatim):**
  - `uv add --prerelease=allow dittolive-ditto`
  - `python3 -m pip install --pre dittolive-ditto`
  - `poetry add dittolive-ditto --allow-prereleases`
- **Stability warning:** Intended for exploratory development and prototypes; check
  <https://docs.ditto.live/sdk/latest/install-guides/python> and PyPI release history
  before upgrading preview wheels.

## `5.4.0-preview.1` additions

Verified from `sdks/python/src/ditto/*.py` at tag `sdk-release-5.4.0-preview.1` (commit
`b0562f8ab19147171a3ccd50ca6d9a419fe1cbb1`). Not yet present in the `5.2.0.dev0` PyPI
wheel (see [`versions.md`](versions.md)):

- **Encryption at rest (`DittoEncryptionKey`):** 32-byte AES-256 local store encryption
  passed via keyword-only `DittoConfig(..., encryption_key=key)` plus `peer.encrypted`
  and five `DittoEncryption*Error` subclasses (`connect.md`, `errors.md`).
- **Store deletion (`Ditto.delete_store`):** Async deletion of a closed local store
  without requiring its encryption key (`connect.md`).
- **Graduated multicast (`MulticastConfig`):** Reliable UDP multicast moved from
  `MulticastBetaConfig` / `peer_to_peer.multicast_beta` to `MulticastConfig` /
  `peer_to_peer.multicast` (`transports.md`).
- **Local attachment availability (`store.is_attachment_available_locally`):** Non-fetching
  async check returning `bool` (`attachments.md`).
- **Classified login failures (`DittoAuthenticationLoginFailureCode`):**
  `failure_code` (`CREDENTIALS_REJECTED` vs `RETRYABLE_OR_UNKNOWN`) and native async FFI
  `auth.login()` (`connect.md`, `errors.md`; `client_info_json` is already in `5.2.0.dev0`).
- **Native async `store.execute()`:** Completes via native FFI continuation instead of
  holding an asyncio thread-pool worker (`store.md`).

## Not yet exposed in Python

Verified absent from `sdks/python/src/ditto/__init__.py` at `sdk-release-5.4.0-preview.1`:

- **Ditto Data Streams:** Not yet exposed in Python. For Data Streams concepts and
  supported SDKs (Kotlin, Swift, Java, Flutter/RN), see the `data-streams` skill if
  installed, otherwise <https://docs.ditto.live/sdk/latest/sync/data-streams>.
- **Subscription priorities** (`Sync.register_subscription` takes only `query` and
  `arguments`).
- **Sync-status / cloud-sync-status observers** (`CAP-14`).
- **Transport-condition observers** (`CAP-06`).
- **Support-bundle export** (`CAP-15`).
- **Windows / macOS Intel wheels** (`CAP-01`, `CAP-02`).
