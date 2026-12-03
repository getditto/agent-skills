# Claude Desktop and Casper models

## The limitation

The Claude desktop app's Chat, Cowork, and Code tabs build their model picker
from **Anthropic's own model configuration**, delivered by the claude.ai web app
to the desktop app (`setAvailableCodeModels`). They do **not** read
`~/.claude/settings.json`.

Consequences:

- The `modelPicker` rows that `casper claude on` writes are used by the
  **terminal `claude`**, not by the desktop app.
- `ditto-claude-*` models do not appear in the desktop app's picker.
- The one Casper model that may appear is the current session's model, which the
  app keeps visible. It is not a picker entry.

This is an Anthropic product limitation, not a Casper bug. It is the same reason
the app shows Anthropic's own model line-up rather than a user's custom models.

## What works

| Surface | Casper models? |
|---|---|
| Terminal `claude` → `/model` | Yes |
| Codex CLI → `/model` | Yes |
| ChatGPT desktop app | Yes, through Codex's config |
| Claude desktop Chat / Cowork / Code | No, alongside Claude |

## The supported alternative: third-party gateway mode

Claude Desktop has a supported **third-party inference provider** mode. It is
configured in `/Library/Application Support/ClaudeCode/managed-settings.json`
(or an MDM profile), not in `~/.claude/settings.json`.

The relevant settings (from Claude Desktop's own managed-configuration schema)
are:

| Setting | Purpose |
|---|---|
| `inferenceProvider` | `gateway` to use a gateway |
| `inferenceGatewayBaseUrl` | Gateway endpoint |
| `inferenceModels` | Model list shown in Chat, Cowork and Code (up to 200) |
| `inferenceGatewayAuthScheme` | `bearer` or `x-api-key` |
| `inferenceGatewayApiKey` | Static key for the gateway |
| `inferenceCredentialKind` | `static`, `helper-script`, `interactive`, `external-idp`, ... |
| `inferenceCustomHeaders` | Extra headers sent to the gateway |
| `deploymentMode` / `disableDeploymentModeChooser` | Let the user pick Claude.ai, third-party, or both |

**Important:** this mode **replaces** Claude for Chat, Cowork and Code. It does
not add Casper models next to Claude models, and it does not preserve the user's
Claude login. It is meant for organizations that want the whole desktop app on
their own gateway.

## Why not use it for Casper?

Casper's design is "keep your own Claude or GPT login, add Casper models".
Desktop gateway mode contradicts that:

- `inferenceModels` replaces the list rather than merging with Anthropic's.
- The app sends all inference to the gateway; Claude is no longer a choice.
- Casper's gateway authenticates with `X-Casper-Key`, while desktop gateway mode
  expects `Authorization: Bearer` or `x-api-key` (plus optional custom headers).

So gateway mode is only appropriate if the explicit goal is "run all of Claude
Desktop through Casper", accepting that Claude models and the Claude login are
gone from that app.

## Recommendation

- Announce and support **terminal Claude Code** and **Codex / ChatGPT desktop
  app** for Casper.
- Do not tell users the Claude desktop app's Code tab supports Casper models.
- If someone asks for Casper in Claude Desktop Chat/Cowork, explain the
  trade-off and treat it as a product decision, not a setup step.
