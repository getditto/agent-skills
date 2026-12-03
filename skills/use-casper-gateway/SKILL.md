---
name: use-casper-gateway
description: >
  Routes plain Claude Code and Codex through the Casper gateway with the `casper`
  CLI: install, login, `casper claude on` / `casper codex on`, `/model` selection,
  `ditto-claude-*` / `casper-*` ids, Auto, status, refresh, update, and the legacy
  `claude-casper` / `codex-casper` launchers. Use when someone installs Casper,
  cannot see Casper models in `/model`, routes Claude Code / Codex / the ChatGPT
  desktop app through Casper, or asks why Claude Desktop shows no Casper models.
allowed-tools: Read, Grep, Glob, Bash
---

# Casper gateway: plain Claude Code and Codex

Casper is Ditto's model gateway. After one install, the user's own `claude` and
`codex` commands route through it: their own Claude / GPT models and logins stay,
and Casper's models appear next to them in `/model`.

Scope: client setup and model selection. Do not put API keys, gateway internals,
or admin-only operations into answers.

## The one thing to get right

**Install once, then keep using `claude` and `codex`.** Do not tell users to use
the old `claude-casper` / `codex-casper` aliases for normal work — the `casper`
CLI replaces them.

```bash
curl -fsSL https://casper.ditto.live/cli/install.sh | bash
```

The installer:

- installs `~/.casper/bin/casper` (plus a `~/.local/bin/casper` link when that
  directory is on `PATH`);
- signs in with Okta if there is no Casper key yet (`casper login`);
- routes Claude Code and Codex on the machine (`casper setup`).

Then:

1. Start `claude` (or `codex`) as usual.
2. Run `/model`.
3. Pick a Casper model or Auto.

## Model ids

| Client | Casper model id | Auto | Other models |
|---|---|---|---|
| Claude Code | `ditto-claude-<id>` | `ditto-claude-auto` | forwarded to Anthropic on the user's own login |
| Codex, ChatGPT desktop app | `casper-<id>` | `casper-auto` | forwarded to OpenAI on the user's own login |

Legacy `claude-ditto-<id>` also works. The user's vendor credential is never
sent to Casper; Casper's key is never sent to the vendor.

## Commands

| Command | What it does |
|---|---|
| `casper status` | Who is signed in, which clients are routed |
| `casper login` | Sign in with Okta; saves a key to `~/.casper/env` |
| `casper setup` | Route both clients (what install runs) |
| `casper claude on` / `off` / `status` | Route Claude Code, undo it, or show state |
| `casper codex on` / `off` / `status` | Route Codex and the ChatGPT desktop app, undo it, or show state |
| `casper refresh` | Reload Casper models into Claude Code's `/model` |
| `casper update` | Update the CLI now |

The CLI updates itself at each Claude Code session start and reloads `/model`
after an update; other commands check at most daily.

## Workflow: set up a machine

```
- [ ] 1. Install with the curl command above.
- [ ] 2. Run `casper status` to confirm sign-in and routing.
- [ ] 3. Open a NEW terminal, start `claude` and `codex`, run `/model`.
- [ ] 4. Pick `ditto-claude-auto` / `casper-auto` or a specific Casper model.
```

Existing sessions do not pick up new routing. Start a new session after install
or `casper ... on`.

## Workflow: a new model is missing from `/model`

1. Run `casper refresh`, then reopen `/model` in a new session.
2. In Claude Code, an already-open `/model` picker does not update. Close and
   reopen it.
3. Check that the model exists and is available to the user: `casper status`,
   then the Casper console's model list and access policy.
4. Models served from Casper's own hardware (for example `dittoaicoder`) are
   **not** offered to plain Claude Code / Codex. Use the launcher for those:
   `claude-casper <model>` or `codex-casper <model>`.
5. If it is still missing, check the local state: `~/.claude/settings.json` has
   `modelPicker.options`, and `~/.casper/.models-refreshed` is updated by the
   session-start hook.

## Claude desktop app: Chat, Cowork, and Code tabs

**Casper models do not appear in the Claude desktop app's model picker.**
The desktop app builds its picker from Anthropic's own model configuration
(the claude.ai web app pushes the list to the app). It does not read the
`modelPicker` rows that `casper` writes to `~/.claude/settings.json`.

- Terminal `claude` → `/model`: **supported**, shows Casper models.
- Claude desktop Chat / Cowork / Code tabs: **not supported** for adding Casper
  models alongside Claude.
- Codex CLI and the ChatGPT desktop app: **supported** through `casper codex on`.

Do not claim the Claude desktop app works for Casper. If someone needs Casper
models in Claude Desktop, the only supported route is its **third-party gateway
mode**, which replaces Claude with the gateway for Chat, Cowork and Code — a
different product decision, covered in
[references/claude-desktop-gateway.md](references/claude-desktop-gateway.md).

## Legacy launchers

`claude-casper` and `codex-casper` still work and the installer does not remove
them. Use them only for:

- models served from Casper's own hardware (`dittoaicoder`);
- a setup that deliberately keeps the old aliases.

For normal use, `claude` and `codex` are the path.

## Troubleshooting

| Symptom | Check |
|---|---|
| `claude` doesn't show Casper models | `casper status`; new session; reopen `/model`; `casper refresh` |
| `claude` says not signed in | `casper login` |
| Models disappeared after a restart | `casper claude on`, then a new session |
| Wrong client routed | `casper claude status`, `casper codex status` |
| CLI is old | `casper update`; it normally updates at session start |
| `dittoaicoder` missing from plain `claude` | Expected — use `claude-casper dittoaicoder` |

## References

| Question | File |
|---|---|
| How does routing work, and what does the installer change? | [references/how-routing-works.md](references/how-routing-works.md) |
| Why doesn't Claude Desktop show Casper models? Can it? | [references/claude-desktop-gateway.md](references/claude-desktop-gateway.md) |
| Install, commands, and troubleshooting | [references/cli-reference.md](references/cli-reference.md) |
