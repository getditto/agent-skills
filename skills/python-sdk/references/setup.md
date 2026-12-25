# Setup and platform configuration — Ditto Python SDK

Covers **CAP-01** (prerequisites, toolchain, package install) and **CAP-02** (platform
permissions, entitlements, build config). For version-by-version package deltas see
[`versions.md`](versions.md).

## Contents

- [CAP-01 Prerequisites, toolchain, package install](#cap-01-prerequisites-toolchain-package-install)
- [CAP-02 Platform permissions, entitlements, build config](#cap-02-platform-permissions-entitlements-build-config)
- [Native library discovery](#native-library-discovery)

## CAP-01 Prerequisites, toolchain, package install

The distribution name on PyPI is **`dittolive-ditto`** and the import module is
**`ditto`**. While the Python SDK is in **Public Preview**, PyPI publishes pre-release
wheels only — you must pass `--pre` (or `--prerelease=allow` in `uv`) when installing.
Source distributions (`sdist`) are intentionally not published because building Ditto
Core requires the internal Rust workspace.

### Supported Python and platforms

- **Python:** **3.10–3.13** (`requires-python = ">=3.10"`, classifiers `3.10`–`3.13`).
  Python 3.9 and earlier are unsupported.
- **Linux:** x86_64 and ARM64 (`aarch64`), **glibc 2.35 or later** (`manylinux_2_35` —
  Ubuntu 22.04+, Debian 12+, Fedora 36+, RHEL/Alma/Rocky 9+). Older glibc distributions
  (such as Ubuntu 20.04 / glibc 2.31) cannot install the prebuilt wheel.
- **macOS:** **macOS 12 or later on Apple Silicon (`arm64`)**. Intel (`x86_64`) macOS
  wheels are not published in Public Preview.
- **Windows:** No Windows wheel is published in Public Preview.
- **Pure-Python runtime dependency:** `cbor2>=5.6,<6`. Each platform wheel bundles the
  matching `libdittoffi` shared library under `ditto/_native/`.

### Installing with `uv` (recommended), `pip`, or `poetry`

```bash
# uv (recommended — manages the Python interpreter and venv)
uv init my-ditto-app
cd my-ditto-app
uv add --prerelease=allow dittolive-ditto
```

```bash
# pip + venv
python3 -m venv .venv
source .venv/bin/activate
python3 -m pip install --pre dittolive-ditto
```

```bash
# poetry
poetry new my-ditto-app
cd my-ditto-app
poetry add dittolive-ditto --allow-prereleases
```

Verify that Python imports `ditto` and loads the bundled `libdittoffi`:

```bash
python3 -c "from ditto import Ditto; print(Ditto.version())"
```

Note that `import ditto` deliberately does **not** load `libdittoffi` — the native
library loads lazily on the first native call (such as `Ditto.version()` or
`Ditto.open(...)`).

## CAP-02 Platform permissions, entitlements, build config

**Support: `partial`.** Python runs as a Linux or macOS CLI/server process rather than a
mobile app bundle, so there is no Android `AndroidManifest.xml`, iOS `Info.plist`, or
Xcode entitlement file to configure inside a Python package.

- **Linux Bluetooth LE:** Requires BlueZ (`bluetoothd`) running and D-Bus permissions for
  the service user. See Ditto's Linux Bluetooth deployment guide:
  <https://docs.ditto.live/sdk/latest/deployment/bluetooth-on-linux>.
- **Linux LAN / mDNS / Multicast:** Requires UDP multicast and TCP ports permitted by
  host firewall rules (`ufw`/`nftables`/security groups); see
  <https://docs.ditto.live/sdk/latest/deployment/network-deployment>.
- **macOS Local Network & Bluetooth:** macOS attributes privacy prompts to the host
  application running Python (for example, Terminal, iTerm, VS Code, or a bundled
  `.app`). Grant Local Network and Bluetooth permissions to that host if LAN or BLE
  discovery is blocked.
- **Supported transports by platform:** Linux supports BLE 5.0+, LAN, WebSockets, and
  reliable UDP multicast; macOS additionally supports AWDL. Wi-Fi Aware is Android-only
  and is a no-op when enabled in Python. For radio selection strategy and full platform
  capability matrices, see the `ditto-mesh-networking` skill if installed, otherwise
  <https://docs.ditto.live/sdk/latest/compatibility/python>.

## Native library discovery

Wheel installs require no environment configuration. When running from a source checkout
or testing a custom `libdittoffi` build, the loader in `ditto/_ffi/loader.py` resolves
`libdittoffi` (`libdittoffi.dylib` on macOS, `libdittoffi.so` on Linux) in this exact
precedence order:

1. `DITTOFFI_LIB_PATH` — exact file path or directory containing `libdittoffi` (explicit
   override; ignored when `DITTOFFI_REQUIRE_BUNDLED=1`).
2. Bundled wheel directory (`ditto/_native/`).
3. `DITTOFFI_SEARCH_PATH` — `os.pathsep`-delimited directories (only when
   `DITTOFFI_REQUIRE_BUNDLED` is not `1`).
4. System library lookup via `ctypes.util.find_library("dittoffi")`.

If no candidate loads, the SDK raises `DittoFfiLibraryNotFoundError` (importable from
`ditto.errors`, not top-level `ditto`) with a `.searched_paths` tuple listing every path
attempted.
