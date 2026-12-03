# How Casper routing works

## What `casper claude on` changes

Claude Code reads `~/.claude/settings.json` (or `$CLAUDE_CONFIG_DIR/settings.json`).
The CLI adds:

- `env.ANTHROPIC_BASE_URL` = Casper's Anthropic gateway
- an `ANTHROPIC_CUSTOM_HEADERS` entry carrying `X-Casper-Key: gpk-...`
- `modelPicker.options`: the Casper models, each as `ditto-claude-<id>`
- `modelOverrides` / auto-compact windows for those models
- a `SessionStart` hook that runs `casper refresh --hook`

`casper claude off` removes what it added and restores the previous state. It
refuses to touch a settings file it does not understand (for example a
symlinked settings file, or Claude Code pointed at another gateway).

## What `casper codex on` changes

Codex reads `~/.codex/config.toml` (or `$CODEX_HOME/config.toml`). The CLI adds
a Casper model provider and the Casper models. The ChatGPT desktop app reads the
same file, so it is routed too.

## Two credentials, never mixed

Every request carries:

1. `X-Casper-Key: gpk-...` — identifies the user to Casper. Never sent to the
   model vendor.
2. `Authorization` / `x-api-key` — the user's own Anthropic or OpenAI
   credential. Forwarded unchanged for non-Casper models, and never logged,
   stored, or archived by Casper.

Casper refuses a request that puts a Casper key in `Authorization` or
`x-api-key`, or that sends any credential header twice.

## Where each model goes

- `ditto-claude-<id>` on Claude Code → Casper's Anthropic-compatible gateway
- `casper-<id>` on Codex → Casper's OpenAI-compatible gateway
- anything else → the user's own Anthropic or OpenAI account, unchanged

So a user can switch between their own Claude / GPT models and Casper models in
the same session.

## Auto

`ditto-claude-auto` and `casper-auto` let Casper pick a model per request from
the user's Auto list. Auto also handles health and failover server-side, so the
client does not need to know which model is healthy.

## Models served from Casper's own hardware

A Casper model that may be served from a machine Casper runs itself (today the
Studio's `dittoaicoder`) is not offered to plain Claude Code or Codex. Such a
machine has one slot, and plain clients do not send the cancel signal Casper
uses to free it. Use the launcher:

```bash
claude-casper dittoaicoder
codex-casper dittoaicoder
```

Auto in a plain client never picks one of those models either.

## Updating

- Claude Code's `SessionStart` hook calls `casper refresh --hook`.
- Every few minutes the hook also checks for a new CLI.
- If a new CLI is installed, the new binary reloads `/model` itself.
- Other `casper` commands check for an update at most once a day.

`casper update` forces the check and reloads `/model`.
