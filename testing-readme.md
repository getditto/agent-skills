# Testing

Every skill ships with executable verification under `tests/<skill>/`. This
file is the map: which harness covers which feature, how to configure your
local environment (`.env`), and what each config key means.

## Harnesses by feature

| Feature / skill | Harness | What it does | Docs |
|---|---|---|---|
| [`dql`](skills/write-dql) (`write-dql`) | [`tests/dql/`](tests/dql/) | Runs every `sql` code block in the skill against real Ditto SDK builds (4.14.6, 5.0.3, 5.1.0, 5.2.0, 5.3.0), proving each documented query works on the versions it claims | [tests/dql/README.md](tests/dql/README.md) |
| [`data-modeling`](skills/data-modeling) | [`tests/data-modeling/`](tests/data-modeling/) | Live-model evals: feeds raw-JSON cases plus the skill to a real AI model and deterministically scores its recommendations against the rubric finding IDs | [tests/data-modeling/README.md](tests/data-modeling/README.md) |
| [`swift-sdk`](skills/swift-sdk) | [`tests/swift-sdk/`](tests/swift-sdk/) | A SwiftPM fixture whose Ditto version pin is an environment variable: one source tree compiled and run against 4.14.6, 5.0.3, 5.1.0, 5.2.0 and 5.3.0, built for macOS / iOS Simulator / iOS device / Mac Catalyst, plus an executed cross-version on-disk upgrade and rollback. Requires macOS and Xcode. | [tests/swift-sdk/README.md](tests/swift-sdk/README.md) |
| [`kotlin-sdk`](skills/kotlin-sdk) | [`tests/kotlin-sdk/`](tests/kotlin-sdk/) | Gradle fixtures: the JVM minimal app and JUnit tests against 5.0.3, 5.1.0, 5.2.0 and 5.3.0 (CI), and an Android app for device runs. | [tests/kotlin-sdk/README.md](tests/kotlin-sdk/README.md) |
| [`flutter-sdk`](skills/flutter-sdk) | [`tests/flutter-sdk/`](tests/flutter-sdk/) | Flutter fixtures pinned in `versions.json` (Flutter, `flutter_lints` and the five `ditto_live` lines 4.14.7, 5.0.4, 5.1.0, 5.2.0, 5.3.0). `minimal_app` runs the published minimal app and the behavior probes for 5.0.4, 5.1.0, 5.2.0 and 5.3.0 through `scripts/run-fixture.sh` and `scripts/run-probes.sh`; `v4_app` covers 4.14.7. `flutter-skill-tests.yml` runs them in CI on Linux (all platforms beyond that are covered by the ditto_live SDK's own matrix), plus snippet analysis, host tests and a from-skill build. | [tests/flutter-sdk/README.md](tests/flutter-sdk/README.md) |
| [`java-sdk`](skills/java-sdk) | [`tests/java-sdk/`](tests/java-sdk/) | A Gradle fixture whose `dittoVersion` property selects the SDK: the Spring Boot minimal app driven over HTTP, behavior probes (threads, coalescing, closed results, errors, lifecycle), two-peer Data Streams and 5.4 encryption tests, and every Java sample in the skill, passed against 5.0.4, 5.1.1, 5.2.0, 5.3.1 and 5.4.0-preview.1 on macOS arm64; `java-skill-tests.yml` runs the same matrix on Linux. | [tests/java-sdk/README.md](tests/java-sdk/README.md) |
| [`rust-sdk`](skills/rust-sdk) | [`tests/rust-sdk/`](tests/rust-sdk/) | A Cargo fixture run against 5.0.4, 5.1.0, 5.2.0 and 5.3.0 on Linux (CI): the minimal app, behavior probes for threads, drop semantics, back-pressure, panics, cancellation and error kinds, the published Tokio patterns, and every Rust sample in the skill. A 4.14.7 fixture checks the v4 API. | [tests/rust-sdk/README.md](tests/rust-sdk/README.md) |
| [`data-streams`](skills/data-streams) | the Kotlin, Swift and Java fixtures | Two Ditto peers in one process over a TCP loopback listener with NGN on: `DataStreamsTest.kt` (JVM, 5.0.3/5.1.0/5.2.0), `DataStreamsTests.swift` (macOS, 5.2.0) and the Java `DataStreamsTest.java` (5.4.0-preview.1) prove the lifecycle, reliability and ownership claims. | [skills/data-streams/README.md](skills/data-streams/README.md) |
| [`csharp-sdk`](skills/csharp-sdk) | [`tests/csharp-sdk/`](tests/csharp-sdk/) | Real NuGet fixtures for 4.14.7/5.0.4/5.1.0/5.2.0/5.3.0; generated native apps, published Console runtime, .NET Framework smoke test, package and source-drift checks. | [tests/csharp-sdk/README.md](tests/csharp-sdk/README.md) |

The Node runners share one config mechanism: the repo-root `.env`, loaded at
startup via `tests/lib/load-env.mjs`. The Swift fixture is shell-driven and
parses the same `.env` itself, with the same precedence rules. New harnesses
should preserve these precedence rules. The Python C# runner parses `.env` without
executing shell code and uses the same environment-first precedence.

## Configuring your environment (`.env`)

1. Copy the sample to the repo root and fill in your values:

   ```bash
   cp .env-sample .env
   ```

2. `.env` is gitignored — it never gets committed. `.env-sample` is the
   checked-in template; when you add a new config key, document it there.

3. Precedence: variables already set in your shell (or CI secrets) **win**
   over `.env`. The file only fills in what's missing, so CI keeps working
   unchanged and you can override ad hoc:

   ```bash
   DM_MODEL_CMD="opencode run" npm run run   # one-off override of .env
   ```

The C# fixtures require `DITTO_OFFLINE_LICENSE` and accept `DITTO_DATABASE_ID`;
they intentionally run offline even when cloud credentials are present. Its generated
apps accept `DITTO_PERSISTENCE_DIRECTORY` for isolated runtime verification.

## Config keys

| Key | Used by | Required | What it is |
|---|---|---|---|
| `DITTO_OFFLINE_LICENSE` | `tests/dql`, `tests/swift-sdk`, `tests/kotlin-sdk`, `tests/java-sdk`, `tests/flutter-sdk` | **Yes** | Offline license token from [portal.ditto.live](https://portal.ditto.live). The DQL harness spins up real Ditto Small Peers; without a license, DQL mutations are blocked. (Legacy alias also accepted: `DITTO_PLAYGROUND_TOKEN`.) |
| `DITTO_DATABASE_ID` | `tests/dql`, `tests/swift-sdk`, `tests/java-sdk` | No | Your Ditto database ID from the portal. Defaults to the offline-playground zero UUID (`00000000-1111-2222-3333-444444444444`) — fine for local-only harness runs. |
| `DITTO_URL` | `tests/swift-sdk`, `tests/java-sdk` | No | The portal's **Connect via SDK** URL. Set together with `DITTO_TOKEN` to additionally exercise the server-authentication path; without them those tests skip themselves and the minimal app runs offline. CI leaves both unset. |
| `DITTO_TOKEN` | `tests/swift-sdk`, `tests/java-sdk` | No | Development-provider token, paired with `DITTO_URL`. |
| `DM_MODEL_CMD` | `tests/data-modeling` | Yes, unless `--prompts-only` | Shell command that runs the model under test. See below. |

### `DM_MODEL_CMD` in detail

The data-modeling harness is model-agnostic. For each case it builds one
self-contained prompt (full skill + raw JSON + context), spawns
`DM_MODEL_CMD`, **pipes the prompt to its stdin**, and captures **stdout** as
the model's response. Any CLI with a non-interactive stdin→stdout mode works:

| Value | Model under test | Reference |
|---|---|---|
| `claude -p` | Claude Code (print mode; uses your existing login) | [Claude Code CLI reference](https://docs.anthropic.com/en/docs/claude-code/cli-usage) |
| `opencode run` | opencode | [opencode CLI docs](https://opencode.ai/docs/cli/) |
| `gemini -p` | Gemini CLI | [gemini-cli repo](https://github.com/google-gemini/gemini-cli) |
| `./wrapper.sh` | Anything you wrap yourself — e.g. `curl` against an OpenAI-compatible endpoint | must read stdin, write only the answer to stdout |

Full contract and tips: [tests/data-modeling/README.md](tests/data-modeling/README.md#how-dm_model_cmd-works)
("How `DM_MODEL_CMD` works").

## CI

GitHub Actions does not use `.env` — the skill-test workflows inject the
`DITTO_OFFLINE_LICENSE` repo secret directly into the environment, which takes
precedence per the rule above:

- `.github/workflows/dql-skill-tests.yml` — triggers on `skills/write-dql/**` or
  `tests/dql/**` changes.
- `.github/workflows/swift-skill-tests.yml` — triggers on `skills/swift-sdk/**`
  or `tests/swift-sdk/**` changes, and runs three jobs: the fixture per version
  line, the four-platform compile matrix, and the cross-version persistence
  matrix.
- `.github/workflows/flutter-skill-tests.yml` — triggers on `skills/flutter-sdk/**`,
  `skills/native-app-config/**` or `tests/flutter-sdk/**` changes, and runs the Flutter
  fixtures on Linux only (all 5.x lines plus the 4.14.7 `v4_app`), plus the
  build-only, snippet-analysis and from-skill jobs that need no license. Platform
  coverage beyond Linux is owned by the ditto_live SDK's own test matrix.

The data-modeling harness is run manually (it spends live-model tokens).

The [C# workflow](.github/workflows/csharp-skill-tests.yml) runs the .NET SDK core
suite on Linux for all four SDK lines, plus .NET 8 compatibility and the published
minimal program. See its harness for explicit skips and device gates.

## JavaScript / React Native / Expo

[JavaScript harness](tests/js-sdk/README.md) tests the shipped assets against real Node
and browser SDKs, verifies permission boundaries and generated native configuration,
and supplies the Expo native build fixture. See its evidence table before treating a
passing typecheck or simulator run as radio/background validation.
