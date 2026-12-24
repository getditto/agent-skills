#!/usr/bin/env python3
"""Fail when a Java block in the java-sdk skill is not code that CI compiles.

scripts/sync-snippets.py generates the blocks between `<!-- snippet: NAME -->` and
`<!-- /snippet -->` from regions marked in tests/ (`// snippet:start NAME` ...
`// snippet:end NAME`), and its --check fails on drift. This script adds the
Java-specific coverage rules it does not enforce:

- Every ```java fence in skills/java-sdk/**/*.md sits inside a generated snippet block,
  so every published Java sample is compiled with -Werror (and most are run) against
  each SDK version in .github/workflows/java-skill-tests.yml.
- Every `java-*` region under tests/java-sdk/minimal-app/src/ is used by some block in
  the skill, so dead examples cannot accumulate.
- No generated ```java block outside references/testing.md contains test-only code
  (the TestDitto helper, `probe:` output, JUnit assertions): published code must work
  when pasted into an application.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
SKILL = ROOT / "skills/java-sdk"
SOURCES = ROOT / "tests/java-sdk/minimal-app"
FENCE = re.compile(r"^(`{3,}|~{3,})\s*java(?:\b|\s|$)", re.IGNORECASE)
ANY_FENCE = re.compile(r"^(`{3,}|~{3,})(.*)$")
OPEN = re.compile(r"^<!-- snippet: ([a-z0-9-]+) -->$")
CLOSE = "<!-- /snippet -->"
REGION = re.compile(r"^\s*(?://|#)\s*snippet:start (java-[a-z0-9-]+)\s*$")
TEST_ONLY = re.compile(
    r"\bTestDitto\b|probe:|\bassert[A-Z]\w*\s*\(|\bassertThrows\b"
    r"|\b\w*SamplesTest\b|\bpair\.server\s*\(|\bcountDown\s*\("
)
TEST_CODE_ALLOWED = {"skills/java-sdk/references/testing.md"}


def main() -> int:
    errors, used = [], set()
    for path in sorted(SKILL.rglob("*.md")):
        relative = path.relative_to(ROOT).as_posix()
        inside = None
        open_line = 0
        fence_char = None
        fence_len = 0
        for number, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            line = raw.strip()
            if fence_char is not None:
                if inside and relative not in TEST_CODE_ALLOWED and TEST_ONLY.search(raw):
                    errors.append(
                        f"{relative}:{number}: generated block '{inside}' contains test-only code "
                        f"({TEST_ONLY.search(raw).group(0).strip()}). Move it outside the snippet "
                        "markers in the fixture.")
                if (line.startswith(fence_char * fence_len)
                        and set(line) == {fence_char}):
                    fence_char = None
                    fence_len = 0
                continue
            opened = OPEN.match(line)
            if opened:
                if inside is not None:
                    errors.append(
                        f"{relative}:{number}: nested snippet block '{opened.group(1)}' inside "
                        f"unclosed '{inside}' (opened at line {open_line}).")
                inside = opened.group(1)
                open_line = number
                used.add(inside)
                continue
            if line == CLOSE:
                inside = None
                continue
            if inside and relative not in TEST_CODE_ALLOWED and TEST_ONLY.search(raw):
                errors.append(
                    f"{relative}:{number}: generated block '{inside}' contains test-only code "
                    f"({TEST_ONLY.search(raw).group(0).strip()}). Move it outside the snippet "
                    "markers in the fixture.")
            fence = ANY_FENCE.match(line)
            if fence:
                marker = fence.group(1)
                if FENCE.match(line) and inside is None:
                    errors.append(
                        f"{relative}:{number}: hand-written Java code fence. Put the code in a "
                        "marked region under tests/java-sdk/minimal-app/src/ and generate it with "
                        "scripts/sync-snippets.py.")
                fence_char = marker[0]
                fence_len = len(marker)
        if inside is not None:
            errors.append(f"{relative}:{open_line}: unclosed snippet block '{inside}'.")

    defined = {}
    for source in sorted(SOURCES.rglob("*")):
        if not source.is_file() or any(part in {"build", ".gradle", "bin"} for part in source.parts):
            continue
        if source.suffix not in {".java", ".kts", ".properties"}:
            continue
        for raw in source.read_text(encoding="utf-8").splitlines():
            match = REGION.match(raw)
            if match:
                defined.setdefault(match.group(1), source.relative_to(ROOT).as_posix())
    for name, source in sorted(defined.items()):
        if name not in used:
            errors.append(f"{source}: region '{name}' is not used by any block in skills/java-sdk")

    for error in errors:
        print(f"error: {error}", file=sys.stderr)
    if errors:
        return 1
    print(f"java-sdk snippets: {len(used)} generated blocks, {len(defined)} fixture regions, all covered")
    return 0


if __name__ == "__main__":
    sys.exit(main())
