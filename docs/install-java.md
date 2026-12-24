# Install the Ditto Java skill

The `ditto-java` plugin ships the `java-sdk` skill, including its references and the
Spring Boot minimal app. The skill covers the Ditto Java Server SDK
(`com.ditto:ditto-java`) 5.0.x–5.3.x and 5.4.0 (verified on 5.4.0-preview.1; GA not yet
released) on Linux, macOS and Windows JVMs. Android is out of scope — use the Kotlin SDK
and the `ditto-kotlin` plugin. Installing a
skill does not install or license the Ditto SDK. No other skill, cloud credentials,
hooks or MCP servers are bundled.

## Contents

- [Choose an installation](#choose-an-installation)
- [Build standalone packages](#build-standalone-packages)
- [Claude Code and Claude Desktop](#claude-code-and-claude-desktop)
- [Codex CLI and Desktop](#codex-cli-and-desktop)
- [Cursor](#cursor)
- [GitHub Copilot CLI](#github-copilot-cli)
- [Antigravity CLI](#antigravity-cli)
- [Gemini CLI](#gemini-cli)
- [OpenCode and direct skill installation](#opencode-and-direct-skill-installation)
- [Activation and getting started](#activation-and-getting-started)
- [Updates and removal](#updates-and-removal)
- [Maintainer notes](#maintainer-notes)

## Choose an installation

| Host | Native route | Offline/local fallback |
|---|---|---|
| Claude Code CLI / Claude Desktop Code tab | Marketplace + `ditto-java` | Local marketplace directory |
| Claude Desktop Customize | Add marketplace and install `ditto-java` | Upload `java-sdk.zip` as a skill |
| Codex CLI / Desktop | Marketplace + plugin browser | Materialized local marketplace |
| Cursor | Team marketplace on Teams/Enterprise | Materialized local plugin, when local imports are allowed |
| GitHub Copilot CLI | Plugin marketplace | Local plugin directory |
| Antigravity CLI | Local native plugin package | Workspace plugin directory |
| Gemini CLI | Local extension package | Direct native skill installation |
| OpenCode / other Agent Skills hosts | Direct skill directory | Copy instead of symlink |

GitHub installation requires access to `getditto/agent-skills` while the repository
is private. For an unmerged PR, use the local package flow from that checkout.

## Build standalone packages

From an accessible clone, using Python 3.9+ (Windows: substitute `py -3`):

```bash
git clone https://github.com/getditto/agent-skills.git
cd agent-skills
python3 scripts/package-sdk-plugin.py --plugin ditto-java --output dist/java
```

Choose a fresh output directory for each build; the packager refuses to overwrite an
existing output. It generates:

| Output | Use |
|---|---|
| `ditto-java-marketplace/` and matching ZIP | Local catalogs for Claude, Codex, Cursor and Copilot |
| `ditto-java-marketplace/plugins/ditto-java/` | Standalone Agent Plugin with host compatibility metadata |
| `ditto-java-plugin.zip` | Same standalone plugin, rooted at `ditto-java/` |
| `ditto-java-antigravity/` and matching ZIP | Antigravity manifest and real skill files |
| `ditto-java-gemini/` and matching ZIP | Gemini extension and real skill files |
| `java-sdk.zip` | Per-skill upload, rooted at `java-sdk/SKILL.md` |
| `SHA256SUMS` | Archive checksums |

ZIP files are distribution artifacts: extract them before using a CLI that expects a
directory. The standalone packages contain real files and need no repository symlinks;
maintainer links to repository docs/tests are rewritten to GitHub URLs.

## Claude Code and Claude Desktop

```text
/plugin marketplace add getditto/agent-skills
/plugin install ditto-java@ditto-plugins
```

For a PR/local package, replace the marketplace source with the absolute path to
`dist/java/ditto-java-marketplace`. Run `/plugin` to inspect the installed skill.
In Desktop **Customize → Plugins**, add the repository as a marketplace and install
**Ditto Java**; where marketplace installation is not offered, use **Skills → Upload a
skill** with `java-sdk.zip`. Start a new session after changing installations.

## Codex CLI and Desktop

```bash
codex plugin marketplace add getditto/agent-skills
```

Start Codex, open `/plugins` and install **Ditto Java**. For a PR/local package,
register the absolute `ditto-java-marketplace` directory instead. The native catalog
is `.agents/plugins/marketplace.json`; its plugin path resolves relative to the
marketplace root. Codex also discovers a copied skill directory at
`.agents/skills/java-sdk/` (project) or `~/.agents/skills/java-sdk/` (personal).

## Cursor

On Teams/Enterprise, open **Dashboard → Plugins & MCPs → Team Marketplaces → Add
Marketplace → Import from Repo** and enter the repository URL, then install
**ditto-java** from Customize. For a local install, copy the materialized
`ditto-java-marketplace/plugins/ditto-java/` directory to
`~/.cursor/plugins/local/ditto-java/` and reload the window. Local imports must be
allowed by the client/team policy. See [Cursor's installation guide](https://cursor.com/docs/plugins).

## GitHub Copilot CLI

```bash
copilot plugin marketplace add getditto/agent-skills
copilot plugin install ditto-java@ditto-plugins
copilot plugin list
```

For a local package, install the absolute path to
`ditto-java-marketplace/plugins/ditto-java`. The repo provides
`.github/plugin/marketplace.json`; Copilot also reads Claude-compatible catalogs.

## Antigravity CLI

```bash
agy plugin install ./dist/java/ditto-java-antigravity
agy plugin list --json
```

Or copy the generated plugin directory into a project's `.agents/plugins/ditto-java/`,
keeping `plugin.json` and `skills/` together.

## Gemini CLI

```bash
gemini extensions install ./dist/java/ditto-java-gemini
gemini extensions list
```

The extension contains a real `skills/java-sdk/` tree and is Java-only.

## OpenCode and direct skill installation

Copy `ditto-java-marketplace/plugins/ditto-java/skills/java-sdk/` into the host's
skill directory — the whole directory, including `references/` and `examples/`, not
only `SKILL.md`. OpenCode reads `skills.paths`; opening this repository in OpenCode
loads every canonical skill through the committed `.opencode/opencode.json`. For a
personal install add the copied directory to `skills.paths` in
`~/.config/opencode/opencode.jsonc`. On Windows copy rather than symlink.

The host discovers the skill; the chosen model (including Kimi through OpenCode) uses
it. Avoid installing the same skill both directly and through a plugin in one host;
duplicate registrations can produce ambiguous skill selectors.

## Activation and getting started

Confirm `java-sdk` appears in the host's skill catalog (plugin hosts may namespace it
as `ditto-java:java-sdk`). Try: **"Use the Ditto Java skill to add a
Spring Boot repository that observes the `cars` collection to this service."** The model
should establish the SDK version line first and read only the matching reference
sections. Generating a project, compiling it and observing sync are separate outcomes;
a successful installation alone establishes none of them.

## Updates and removal

Use the host's plugin/extension update and uninstall controls for the installed
source, e.g. `copilot plugin update ditto-java`, `gemini extensions uninstall
ditto-java`, `agy plugin uninstall ditto-java`; Claude, Codex and Cursor expose
plugin management in their plugin UI. Rebuild local packages to pick up source changes;
replace or remove direct folder copies at their installation path.

## Maintainer notes

Regenerate metadata with `python3 scripts/package-sdk-plugin.py --plugin ditto-java
--sync-manifests`; check it with `--check`. The plugin identity and version come from
`plugins/ditto-java/.claude-plugin/plugin.json`. Sync updates only the Java entry in
the shared host catalogs and preserves entries owned by other SDK plugins. Each host
still needs an installation/activation run on its supported client before being
described as runtime-verified; structural package checks are not that.
