# `casper` CLI reference

## Install

```bash
curl -fsSL https://casper.ditto.live/cli/install.sh | bash
```

Options:

- `bash -s -- --no-setup` — install the CLI only, do not route clients.
- Running it again updates the CLI and routes clients that are not routed yet.

Requirements: macOS or Linux, `curl`, Python 3.9+ on `PATH`.

Installed files:

| Path | Purpose |
|---|---|
| `~/.casper/bin/casper` | The CLI |
| `~/.local/bin/casper` | Link, when that directory is on `PATH` |
| `~/.casper/env` | `DITTO_GPU_KEY`, `CASPER_EMAIL`, optional `CASPER_BASE_URL` |
| `~/.casper/login.json` | Account, key id, key digest, API base |
| `~/.casper/.update-checked` | Last update check |
| `~/.casper/.models-refreshed` | Last `/model` refresh |

## Commands

### `casper login`

Browser sign-in with Okta and PKCE. Saves a new personal key in `~/.casper/env`.
Use `--paste-code` over SSH, `--no-browser` to print the URL.

### `casper setup`

Routes Claude Code and Codex on this computer. This is what the installer runs.
A client that was deliberately turned off with `casper claude off` /
`casper codex off` stays off.

### `casper claude on|off|status`

Routes, unroutes, or reports Claude Code. `--settings <path>` targets a specific
settings file.

### `casper codex on|off|status`

Routes, unroutes, or reports Codex (and the ChatGPT desktop app).
`--codex-home <path>` targets a specific Codex home.

### `casper refresh`

Reloads Casper's model list into Claude Code's `/model`.

- `casper refresh --hook` is the silent SessionStart form.
- The hook refreshes at most every 5 minutes.
- An already-open `/model` picker does not update; close and reopen it.

### `casper update`

Updates the CLI and reloads `/model`.

- The hook checks for a new version at every session start.
- Other commands check once a day.
- `CASPER_CLI_AUTO_UPDATE=0` disables automatic updates.
- `casper update --quiet` is what background checks use.

### `casper status`

Shows the signed-in account and which clients are routed.

## Troubleshooting

| Symptom | Check |
|---|---|
| `/model` has no Casper rows | Run `casper refresh`; open a new session; reopen `/model` |
| New model missing | Same as above; check the model is visible and the user has access |
| `not signed in` | `casper login` |
| `claude` still goes to Anthropic | `casper status`; `casper claude on`; new session |
| Codex still uses OpenAI | `casper status`; `casper codex on`; restart Codex |
| CLI says it is not the installed one | Run the installer, or use `~/.casper/bin/casper` |
| `dittoaicoder` not in plain `claude` | Expected; use `claude-casper dittoaicoder` |
| Update didn't happen | `casper update`; check `CASPER_CLI_AUTO_UPDATE` |

## Verification

```bash
casper status
claude    # then /model
codex     # then /model
```

Both pickers should list `Auto` plus the Casper models the user can access.
