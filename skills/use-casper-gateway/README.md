# use-casper-gateway

Sets up and troubleshoots the Casper CLI, which routes plain `claude` and
`codex` through Ditto's model gateway. Covers install, `casper login`,
`casper claude on`, `casper codex on`, `/model` selection, the
`ditto-claude-*` / `casper-*` model ids, Auto, the legacy launchers, and the
Claude Desktop model-list limitation.

- **Client:** `casper` CLI, Python 3.9+, macOS / Linux
- **Claude Code:** any version that supports `modelPicker` in
  `~/.claude/settings.json`
- **Codex:** any version that supports a custom model provider in
  `config.toml`
- **Claude Desktop Chat / Cowork / Code:** not supported for Casper models
  alongside Claude. See `references/claude-desktop-gateway.md`.
- **Last verified:** 2026-12-02, against the live gateway and CLI release
  `84e0d03e`

## Install

```bash
curl -fsSL https://casper.ditto.live/cli/install.sh | bash
```

Then start `claude` or `codex`, run `/model`, and pick a Casper model or Auto.

## Scope

This skill is about client setup and model selection. It does not cover Casper
administration, gateway internals, or model access policy configuration.

## Note for this repo

Casper is an internal Ditto service. Before this repo is published for customer
use, decide whether a Casper skill belongs here. The content in this skill is
limited to user-facing behavior; it contains no internal hostnames, cloud
projects, deploy details, or credentials.
