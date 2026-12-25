#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
HARNESS="$ROOT/tests/python-sdk"
PYTHON_VERSION="${PYTHON_VERSION:-3.12}"

# Load repo-root .env without overriding already-exported environment variables.
if [[ -f "$ROOT/.env" ]]; then
  while IFS= read -r line || [[ -n "$line" ]]; do
    line="${line#"${line%%[![:space:]]*}"}"
    [[ -z "$line" || "$line" == \#* || "$line" != *=* ]] && continue
    key="${line%%=*}"
    val="${line#*=}"
    val="${val#\"}"
    val="${val%\"}"
    val="${val#\'}"
    val="${val%\'}"
    if [[ -n "$val" && -z "${!key:-}" ]]; then
      export "$key=$val"
    fi
  done < "$ROOT/.env"
fi

if [[ -z "${DITTO_OFFLINE_LICENSE:-}" ]]; then
  echo "ERROR: DITTO_OFFLINE_LICENSE is not set." >&2
  exit 1
fi

cd "$HARNESS"

TMP_PERSIST="$(mktemp -d)"
trap 'rm -rf "$TMP_PERSIST"' EXIT

echo "=== Running minimal_app/main.py ==="
DITTO_PERSISTENCE_DIRECTORY="$TMP_PERSIST/minimal" \
  uv run --frozen --python "$PYTHON_VERSION" python minimal_app/main.py

echo "=== Running pytest probes and samples ==="
uv run --frozen --python "$PYTHON_VERSION" pytest -s
