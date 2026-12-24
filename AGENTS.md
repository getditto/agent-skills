# AGENTS.md

Guidance for AI coding agents working in this repository. Tool-specific
pointer files (`CLAUDE.md`, etc.) delegate to this file.

## What This Repository Is

A tool-agnostic collection of **agent skills** for [Ditto](https://ditto.com)
— the peer-to-peer sync platform. Skills follow the cross-tool `SKILL.md`
convention and work with Claude Code, opencode, Codex, Gemini, and any other
agent tool that loads skills. Topics include Ditto's offline-first database,
CRDTs, mesh networking, and the DQL query language.

**Note: this repo is intended to become PUBLIC for customer use. Do not add
skills or content that are not appropriate for customer use.**

## Repository Layout

```
skills/                        # Canonical skills — the portable unit
├── write-dql/
│   ├── SKILL.md               # Skill entry point (YAML frontmatter + body)
│   ├── references/            # Detailed reference docs loaded on demand
│   ├── examples/              # Worked examples
│   ├── best-practices.md
│   └── README.md              # Human-facing docs for the skill
└── ditto-mesh-networking/

agents/                        # Portable agent definitions (markdown)
└── ditto-dql/                 # Namespaced by the plugin that ships them
    └── dql-expert.md

tests/                         # Per-skill test harnesses
├── dql/                       # Historical DQL harness directory (skill: write-dql)
│   ├── catalog/  scripts/  runner/  fixtures/  sdks/
│   └── README.md
├── data-modeling/             # data-modeling: live-model JSON-review evals
│   ├── cases/  runner/
│   └── README.md
├── swift-sdk/                 # swift-sdk: SwiftPM fixture run against 3 SDK lines
│   ├── Sources/  Tests/  scripts/
│   └── README.md
├── kotlin-sdk/                # kotlin-sdk: Gradle fixtures — JVM (5.x) and Android (4.14.x)
│   ├── minimal-app/  android-app/
│   └── README.md
├── flutter-sdk/               # flutter-sdk: pins (versions.json, .fvmrc) and Flutter fixtures
│   ├── minimal_app/  v4_app/  scripts/
│   └── README.md
├── java-sdk/                  # java-sdk: Spring Boot Gradle fixture run against 5.0.4–5.4.0-preview.1
│   ├── minimal-app/  scripts/
│   └── README.md
├── csharp-sdk/                # csharp-sdk: xUnit suite against 4.14.7–5.3.0 + generated starters
│   ├── Core/  LegacyStarter/  LegacyStarterTests/  MinimalApp/  LegacySmoke/  scripts/
│   └── README.md
└── rust-sdk/                  # rust-sdk: Cargo fixture (5.x) + behavior probes, v4 fixture
    ├── minimal-app/  v4-app/  scripts/
    └── README.md

plugins/                       # Claude Code plugin wrappers (thin)
├── ditto-dql/                 # One plugin per skill it ships
│   ├── .claude-plugin/plugin.json
│   ├── skills/write-dql -> ../../../skills/write-dql        (symlinked dir)
│   └── agents -> ../../agents/ditto-dql         (symlinked dir)
├── ditto-mesh/
│   ├── .claude-plugin/plugin.json
│   └── skills/ditto-mesh-networking -> ../../../skills/ditto-mesh-networking
├── ditto-subscriptions/
│   ├── .claude-plugin/plugin.json
│   └── skills/sync-subscriptions -> ../../../skills/sync-subscriptions
├── ditto-data-modeling/
│   ├── .claude-plugin/plugin.json
│   └── skills/data-modeling -> ../../../skills/data-modeling
├── ditto-data-streams/
│   ├── .claude-plugin/plugin.json
│   └── skills/data-streams -> ../../../skills/data-streams
├── ditto-swift/
│   ├── .claude-plugin/plugin.json   (+ generated Codex/Cursor/Gemini/portable manifests)
│   └── skills/swift-sdk -> ../../../skills/swift-sdk
├── ditto-kotlin/
│   ├── .claude-plugin/plugin.json   (+ generated Codex/Cursor/Gemini/portable manifests)
│   └── skills/kotlin-sdk -> ../../../skills/kotlin-sdk
├── ditto-flutter/
│   ├── .claude-plugin/plugin.json   (+ generated Codex/Cursor/Gemini/portable manifests)
│   └── skills/{flutter-sdk,native-app-config} -> ../../../skills/<name>
├── ditto-dotnet/
│   ├── .claude-plugin/plugin.json   (+ generated Codex/Cursor/Gemini/portable manifests)
│   └── skills/csharp-sdk -> ../../../skills/csharp-sdk
├── ditto-java/
│   ├── .claude-plugin/plugin.json   (+ generated Codex/Cursor/Gemini/portable manifests)
│   └── skills/java-sdk -> ../../../skills/java-sdk
└── ditto-rust/
    ├── .claude-plugin/plugin.json   (+ generated Codex/Cursor/Gemini/portable manifests)
    └── skills/rust-sdk -> ../../../skills/rust-sdk

.claude-plugin/marketplace.json  # Claude Code marketplace manifest
.opencode/opencode.json          # opencode project config (skills.paths)
.agents/plugins/marketplace.json # SDK plugins: Codex
.cursor-plugin/marketplace.json  # SDK plugins: Cursor
.github/plugin/marketplace.json  # SDK plugins: Copilot CLI

docs/                          # Contributor-facing docs
├── SKILLS-TEMPLATE.md         # Template for any skill
├── SDK-SKILL-TEMPLATE.md      # Normative spec for per-language SDK skills
└── templates/sdk-skill/       # Fillable skeleton; copy to skills/<lang>-sdk/
```

## The Skill Convention

- Every skill is `skills/<name>/SKILL.md` where `<name>` is lowercase
  hyphen-separated and matches the frontmatter `name`.
- Frontmatter **must** include `name` and `description`. The description is
  the trigger: cover what the skill does and when to use it, front-loading
  concrete keywords. Third person, not "I help with...".
- Keep `SKILL.md` lean (routing + core guidance). Put long reference material
  in `references/` and `examples/`, linked from the body — agents load those
  on demand, which keeps context/token budgets small.
- See `docs/SKILLS-TEMPLATE.md` for the authoritative template and
  `CONTRIBUTING.md` for the end-to-end authoring workflow.
- **Per-language SDK skills** (`skills/kotlin-sdk/`, `skills/swift-sdk/`, …) have a
  stricter spec: `docs/SDK-SKILL-TEMPLATE.md`. It defines a twenty-item capability
  contract (CAP-01 … CAP-20) that every language skill must address, in the same
  order, so the nine SDK skills stay comparable and unsupported capabilities are
  declared rather than silently absent. Copy `docs/templates/sdk-skill/` rather than
  scaffolding by hand.
- **Concept skills own semantics; SDK skills own syntax.** `dql`, `data-modeling`,
  `sync-subscriptions`, `ditto-mesh-networking` and `data-streams` explain how Ditto works once,
  language-agnostically. An SDK skill explains how to express that in one language
  and links back rather than restating — duplicated concept material drifts, and
  `CONTRIBUTING.md` §4 forbids citing one file in this repo as the source for another.

## Claude Code Marketplace

`.claude-plugin/marketplace.json` stays at the repo root (required by
`/plugin marketplace add`). Each entry's `source` points at a thin wrapper
under `plugins/<plugin>/` containing `.claude-plugin/plugin.json` plus a real
`skills/` directory holding **one symlink per skill that plugin ships**, plus
— if it ships agents — an `agents` symlink pointing at that plugin's namespaced
subdirectory under `agents/`. Skill content is never duplicated in the wrapper.

The SDK plugins (`ditto-swift`, `ditto-kotlin`, `ditto-java`, `ditto-flutter`, `ditto-dotnet`, `ditto-rust`) also have generated portable/Codex/Cursor
metadata and a Gemini extension manifest. Run
`python3 scripts/package-sdk-plugin.py --plugin <name> --sync-manifests` after changing
a plugin's canonical Claude manifest; `--check` is enforced in CI. Release packages materialize scoped symlinks into real
files in ignored build outputs or CI artifacts. See `docs/install-swift.md`, `docs/install-kotlin.md`,
`docs/install-flutter.md`, `docs/install-csharp.md`, `docs/install-java.md` and `docs/install-rust.md` for all installation surfaces.

**Agents must be linked as a directory, not as individual files.** Claude Code
follows a symlinked *directory* but not a symlinked *file*: an
`agents/foo.md -> ../../../agents/foo.md` link is silently dropped and the
agent never loads. Hence `agents/<plugin>/` namespacing.

**Plugins are scoped — never symlink the whole `skills/` or `agents/` tree
into a wrapper.** Users install only the skills they ask for: `ditto-dql`
ships the DQL skill and its agent; `ditto-mesh` ships the
ditto-mesh-networking skill. A new skill gets its own plugin unless it genuinely belongs to an
existing one, because adding it to an existing wrapper changes what that
plugin installs for everyone who already has it. CI enforces the scoping.

## Tests

`tests/<skill>/` holds executable verification for a skill's documented
examples. For DQL: `tests/dql` runs every ```sql block in `skills/write-dql/`
against real Ditto SDK versions (see `tests/dql/README.md`). For
data-modeling: `tests/data-modeling` feeds raw-JSON cases plus the skill to
live AI models and deterministically scores the recommendations against the
rubric finding IDs in `skills/data-modeling/references/workflow.md` (see
`tests/data-modeling/README.md`). For the SDK skills: `tests/swift-sdk` and
`tests/kotlin-sdk` (and `tests/rust-sdk`, `tests/java-sdk`) compile and run each skill's `examples/minimal-app.md` program
against the supported SDK versions; the published program is generated from the
fixture by `scripts/sync-snippets.py`, and `--check` fails when it drifts.
`tests/flutter-sdk` does the same for `flutter-sdk` with Flutter fixtures pinned in
`versions.json` (`minimal_app` for 5.0.4, 5.1.0, 5.2.0 and 5.3.0, `v4_app` for 4.14.7), and also
formats and analyzes every hand-written Dart fence in the skill (see
`tests/flutter-sdk/README.md`). `tests/csharp-sdk` runs an xUnit suite against Ditto
4.14.7, 5.0.4, 5.1.0, 5.2.0 and 5.3.0, including the shared starter code and every ```csharp block
in the skill's references (`tests/csharp-sdk/scripts/verify-snippets.py` fails on drift),
and builds the generated starters. The `data-streams` concept skill has no
harness of its own: its executed claims come from the two-peer Data Streams tests in
the Kotlin, Swift and Java fixtures (`DataStreamsTest.kt`, `DataStreamsTests.swift`, `DataStreamsTest.java`). CI workflows:

- `.github/workflows/ci.yml` — validates JSON manifests and SKILL.md
  frontmatter, checks marketplace `source` targets exist, and enforces that
  each plugin wrapper only symlinks the skills/agents it declares.
- `.github/workflows/dql-skill-tests.yml` — macOS matrix run of the DQL
  harness; triggers on changes to `skills/write-dql/**` or `tests/dql/**`.
- `.github/workflows/swift-skill-tests.yml` — macOS matrix run of the Swift fixtures,
  generated starter and platform builds; the test job also runs 5.2.0 for Data Streams,
  and the test/starter/platform matrices include the stable 5.3.0 (the starter
  job accepts stable releases only).
- `.github/workflows/kotlin-skill-tests.yml` — Ubuntu run of the Kotlin JVM fixture
  against 5.0.3, 5.1.0, 5.2.0 and 5.3.0, including the two-peer Data Streams tests; the
  Android (4.14.x) leg is manual.
- `.github/workflows/java-skill-tests.yml` — Ubuntu run of the Java Spring Boot fixture
  against 5.0.4, 5.1.1, 5.2.0, 5.3.1 and 5.4.0-preview.1 (the app over HTTP, behavior
  probes, every published Java sample, and on 5.4 the two-peer Data Streams and
  encryption tests), plus `tests/java-sdk/scripts/verify-snippets.py`.
- `.github/workflows/flutter-skill-tests.yml` — Linux-only run of the Flutter fixtures
  (5.0.4, 5.1.0, 5.2.0, 5.3.0 and the 4.14.7 `v4_app`), plus the Dart fence analysis and a
  rebuild of the minimal app from the skill's Markdown. Platform coverage beyond Linux
  is owned by the ditto_live SDK's own test matrix; the multi-platform legs were
  removed on 2026-12-10 (the historical results are in tests/flutter-sdk/README.md).
- `.github/workflows/csharp-skill-tests.yml` — Linux-only run of the .NET SDK suite
  against 4.14.7–5.3.0, including .NET 8 compatibility and the published minimal
  program. The Windows/macOS desktop, net48 and MAUI legs were removed on 2026-12-10
  for the same reason.
- `.github/workflows/rust-skill-tests.yml` — Ubuntu run of the Rust fixture against 5.0.4,
  5.1.0, 5.2.0 and 5.3.0 (minimal app, behavior probes, Tokio patterns, every published Rust
  sample, `clippy -D warnings`), plus the 4.14.7 fixture.

Local harness config lives in the repo-root `.env` (gitignored; copy
`.env-sample`). Both runners auto-load it via `tests/lib/load-env.mjs`;
environment variables (and CI secrets) always take precedence. Keys:
`DITTO_OFFLINE_LICENSE` (tests/dql, tests/swift-sdk, tests/kotlin-sdk, tests/java-sdk, tests/flutter-sdk,
tests/csharp-sdk and tests/rust-sdk, required),
`DITTO_DATABASE_ID` (optional), `DITTO_URL` + `DITTO_TOKEN` (tests/swift-sdk and
tests/java-sdk, optional — enables the server-authentication leg), `DM_MODEL_CMD`
(tests/data-modeling, required). `tests/swift-sdk/scripts/*.sh` and
`tests/flutter-sdk/scripts/*` read the same `.env` with their own parsers.
Overview for contributors: `testing-readme.md`.

## Releases

A release publishes the skills as a **slim, versioned artifact** that the
`dittosh` CLI (`dittosh skills add|update|versions`) downloads — instead of the
full repo tarball, which includes `tests/`, `docs/` and other repo-only content
that end users should never pay to download. The release machinery lives in
`.github/workflows/release.yml`; this section is everything an agent needs to
cut a release when asked.

### What a release produces

Each release tag (`v*`) gets two assets, built by the workflow:

- `ditto-skills.tar.gz` — `skills/` + `LICENSE.md` + `skills-manifest.json`
  at the archive root. Nothing else: the workflow **fails** if `tests/`,
  `docs/`, `plugins/`, `scripts/` or `.github/` entries sneak into the archive,
  and if any `skills/*/SKILL.md` is missing from it.
- `skills-manifest.json` — name/path/description per skill, parsed from
  `SKILL.md` frontmatter by `scripts/build-release-manifest.py`.

The workflow runs `scripts/validate-sdk-skills.py` and
`scripts/sync-snippets.py --check` first, so a release can never ship a skill whose
published example has drifted from its test fixture, or a skill that links to files
outside `skills/`. Code copied from `tests/` into skills is generated: edit the test,
then run `python3 scripts/sync-snippets.py` (see CONTRIBUTING.md, "Keep skills
self-contained").

Optional release summaries live in `docs/releases/<tag>.md`; the workflow
prepends them to the generated skill list. See `docs/release-validation.md`
for the v0.5.0 CLI verification checklist.

### Preconditions (check all of these before releasing)

1. `gh auth status` — authenticated, token has `repo` scope.
2. `git checkout main && git pull` — clean tree, up to date.
3. **CI green on main** — `gh run list --branch main --limit 5`; the commit
   being tagged must have passing CI (validate + skill test workflows).
4. **Content review** — this repo is intended to become PUBLIC. Skim the diff
   since the last tag (`git log <last-tag>..main --stat`); confirm nothing
   customer-inappropriate is being published.
5. **Decide the version** — semver, bumping from the last tag
   (`git tag -l 'v*' --sort=-v:refname | head -1`): patch for skill content
   fixes, minor for a new skill, major for layout/convention changes.

### How to cut the release

Preferred — manual dispatch (the workflow creates the tag at the current
`main` HEAD):

```bash
gh workflow run Release -f tag=vX.Y.Z
```

Equivalent — push a tag yourself (the workflow triggers on the push):

```bash
git tag vX.Y.Z && git push origin vX.Y.Z
```

### Verify afterwards (always do this)

```bash
gh run list --workflow=release.yml --limit 1     # run succeeds
gh release view vX.Y.Z                            # both assets attached, notes list every skill
```

Then the end-to-end check from the consumer side, if `dittosh` is available:

```bash
GITHUB_TOKEN=$(gh auth token) dittosh skills versions            # vX.Y.Z shows as latest, slim_asset: yes
GITHUB_TOKEN=$(gh auth token) dittosh skills add write-dql --ref vX.Y.Z --agent claude --project "$(mktemp -d)"
```

If the workflow fails, read the log (`gh run view --log`), fix, and re-run —
do not delete and re-push a tag that has already published a release; cut a
new patch version instead.

## MCP Servers

The root `.mcp.json` (Claude-format) exposes `ditto-docs` (Ditto
documentation) and `ditto-inkeep` (Ditto AI assistant). Other tools can point
at the same remote endpoints with their own MCP config.

## Working Agreements

- Never commit directly to `main`; work on a branch tied to a Linear issue
  (e.g. `sdks-4838/...`).
- Minimal diffs; don't reformat unrelated content.
- The DQL skill documents Ditto SDK 4.14.x (LTS), 5.0.x, 5.1.x, 5.2.0 and 5.3.0. 5.1+
  ships JOINs, composite (multi-column) indexes, `RETURNING` on INSERT/UPDATE,
  and `ADVISE`; the harness also runs `@dittolive/ditto@5.2.0` and `5.3.0`,
  including the 5.3 numeric-grouping and string-literal changes.
- For new Swift/Kotlin/Java/JavaScript/Flutter apps, resolve the latest stable release through
  SwiftPM/Maven Central/npm/pub.dev unless the user names a version. 5.3.0 (5.3.1 stable /
  5.4.0-preview.1 preview for Java) is the skills’ knowledge baseline, not a fixed recommendation;
  keep exact pins in test fixtures for reproducibility.

## JavaScript platform family

`skills/js-sdk/` owns the twenty-capability JavaScript/TypeScript API contract.
`js-node`, `js-web`, `js-react-native`, and `js-expo` are companion platform workflows;
`native-app-config` owns reusable Apple/Android OS declarations. `ditto-js` ships all
six scoped skill directories so sibling links and the Expo generator work after install.
Swift links to the same native configuration; future SDK adapters should reuse it.

`tests/js-sdk/` executes the shipped assets against Node and browser WASM, and generates
the Expo native fixture. Run `python3 scripts/package-js-plugin.py --sync-manifests`
after changing its Claude manifest; `--check` verifies generated host metadata.
Native compilation, emulator runtime, and physical-radio checks are separate evidence
levels and must be reported separately.
