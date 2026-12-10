# Ditto .NET SDK skill verification

The fixtures use real NuGet packages and native Ditto stores. No SDK mock establishes
API or persistence correctness. Requires Python 3.9+, .NET 10 SDK and a valid offline
license in the environment or repository `.env`; environment values win. Optionally
set `DITTO_DATABASE_ID` to the database bound to the license. Tests never need cloud
credentials. Raw native traces are kept in ignored `artifacts/<version>-<tfm>/runtime.log`;
the runner prints test diagnostics only. Review raw logs for application data before sharing.

## Run locally

From the repository root:

```bash
python3 tests/csharp-sdk/scripts/run.py --all
python3 tests/csharp-sdk/scripts/run.py 5.2.0 --framework net8.0
# With .NET 11 SDK on PATH:
python3 tests/csharp-sdk/scripts/run.py 5.2.0 --framework net11.0
python3 tests/csharp-sdk/scripts/verify-minimal.py
python3 tests/csharp-sdk/scripts/verify-package.py
python3 tests/csharp-sdk/scripts/verify-starters.py --runtime
python3 -m unittest discover -s tests/csharp-sdk -p 'test_*.py' -v
python3 scripts/validate-sdk-skills.py
python3 scripts/package-sdk-plugin.py --plugin ditto-dotnet --check
```

The net8 run additionally needs the .NET 8 runtime. Fixed matrix pins are 4.14.7,
5.0.4, 5.1.0, 5.2.0 and 5.3.0-rc.5; generated projects resolve current stable v5 by
default and never select the prerelease implicitly.
Core tests link the exact canonical starter sources. Sync-checking embedded template
copies and byte-checking the minimal program prevent tests from validating a different
implementation than customers receive.

The core suite covers parameterized CRUD, POCO/record conversion, explicit GUID/time/
decimal representations, integer/null/nested/array values, observer lifetime, manual
and Task-based back-pressure, DTO dictionary/JSON writes, indexing/eviction,
transactions, same-version reopen, attachment bytes, TCP replication/presence and
starter rollback/retry/field-preserving edits. Public-API assertions guard the Data
Streams and encryption-configuration absence claims. The rc5-only probes cover all four
subscription priorities and their Normal default, inspection/cancellation/replacement,
nonblocking `ExecuteAsync`, classified login-error shape, and repeated disk-observer
`Stop()`. Login classification is compile/API-checked, not a credentialed cloud test;
priority tests do not prove network scheduling. Timeouts fail rather than treating a hung
native host as success.

**Known skip:** the commit/rollback transaction probe hangs on macOS ARM64 with 5.0.3
and 5.0.4. The regular 5.0.4 matrix explicitly skips it (on all hosts until investigated).
Other versions execute it. The 45-second blame watchdog remains enabled; to reproduce
the 5.0.x failure, remove the `DITTO_50` skip in `StoreTests.cs` and filter that test.
Do not infer a root cause or general transaction-support guarantee from this observation.

## What the harness covers

The repository harness covers real store queries, serialized values, observers,
back-pressure, DTO dictionary/JSON writes, transactions, persistence, attachments,
TCP replication/presence, and the exact shared starter implementation. It verifies the
loaded SDK version. Known failures are explicit skips with a reason; they are not passes.
A test-host watchdog prevents a native deadlock from hanging CI indefinitely.

Generated-app checks install templates in an isolated hive, generate outside the source
tree, compile the output and exercise the published console app. Source synchronization
checks prevent embedded template copies from drifting from the tested adapter. The
normative minimal program is byte-compared with its compiled fixture.

Every ```csharp block in the skill's references and SKILL.md is copied from a region
of `Core/ReferenceSnippetTests.cs`, which runs against the real SDK (compile-only
regions are marked). `scripts/verify-snippets.py` fails when a published block drifts
from its region, has no source, or a region goes unused.

## Evaluating agents with the skill

When testing another agent, install only the packaged skill into a fresh workspace,
request a realistic app/fix without supplying the intended answer, then build/run the
result. Record host/model, selected package, skill reads and the artifacts. Portability
means the files follow the convention, not that every model has been behavior-certified.

## Generated projects and native deployment

The generator verifier uses an isolated `dotnet new` hive and temporary output outside
the source tree. Desktop checks compile Console/Avalonia/Uno, publish Console, and,
with `--runtime`, exercise its CLI through two processes to prove persistence. It checks
CRUD observations and field-preserving edits, with deadlines and a nonzero-exit check.
A negative control verifies that WebAssembly is rejected by the project target.

```bash
# Windows x64: desktop projects plus net48/net481/net10.0-windows WinForms
python tests/csharp-sdk/scripts/verify-starters.py --platform windows --runtime
dotnet build tests/csharp-sdk/LegacySmoke
# Run the built LegacySmoke.exe on Windows with DITTO_OFFLINE_LICENSE configured.

# Hosts with matching workloads/toolchains; these are build gates, not device tests
python3 tests/csharp-sdk/scripts/verify-starters.py --platform android
python3 tests/csharp-sdk/scripts/verify-starters.py --platform apple --apple-target ios
python3 tests/csharp-sdk/scripts/verify-starters.py --platform apple --apple-target maccatalyst
```

The net48 executable links the real shared service with C# 7.3, loads the native DLL,
writes and awaits an observer, then deletes and shuts down. It complements Framework
reference-assembly cross-compilation, which cannot verify native loading on Windows.
Traditional packages.config and GUI interaction still require separate validation.

Shared starter code has two copies with the same public API: `assets/common` (modern,
nullable-annotated C# 12, used by Console, Avalonia, Uno and MAUI) and
`assets/common-legacy` (C# 7.3, used by every WinForms target because it also builds for
.NET Framework). `Core` compiles the modern copy; `LegacyStarterTests` runs the same
`Core/StarterTests.cs` against the legacy copy, compiled as its own C# 7.3 assembly by
`LegacyStarter`, and `scripts/run.py` runs both for every v5 version. Change both copies
together, run `python3 tests/csharp-sdk/scripts/sync-starters.py`, then run the affected
SDK and starter checks. Build artifacts and local stores must never enter plugin archives.

## Recorded evidence

| Gate | Result on this checkout |
|---|---|
| Earlier real core matrix, macOS ARM64, .NET 10 | 4.14.7: 10 passed; 5.0.4: 51 passed, 2 explicit 5.0.x transaction skips; 5.1.0 and 5.2.0: 53 passed each; C# 7.3 starter copy: 20 passed on each v5 version (2026-11-14, including executed reference snippets) |
| Ditto 5.2.0 compatibility rerun, macOS ARM64, .NET 10 | 54 core + 20 C# 7.3 starter tests passed (2026-12-10) after adding the cross-version encryption-surface assertion |
| Ditto 5.3.0-rc.5, macOS ARM64, .NET 10 | 58 core + 20 C# 7.3 starter tests passed (2026-12-10), including the rc5 async, priority, auth-shape and disk-observer probes |
| .NET 8 with Ditto 5.2.0 | Passed |
| .NET 11 with Ditto 5.2.0 | 53 + 20 passed on macOS ARM64 (2026-11-15) |
| Generated Console, Avalonia, Uno desktop | Build passed |
| Published Console | CRUD, observer updates and process-restart persistence passed |
| net48 WinForms | Cross-compile and Windows CI native smoke passed |
| MAUI Android | Build passed; device behavior pending |
| MAUI Mac Catalyst | Matching-toolchain CI build passed; separate .NET 11 evaluation also builds with normal Xcode validation |
| MAUI iOS / Windows | CI builds passed; destination GUI/device execution pending |
| Cloud, radios/background execution, GUI interaction | Not verified |
| Cross-version on-disk upgrade/downgrade | Not verified; same-version reopen only |
| Independent skill-guided app generation | Five platform evaluations completed; see separate report for post-review repairs and UI limits |

The earlier starter matrix passed all 19 jobs in [CI run 42951049915](https://github.com/getditto/agent-skills/actions/runs/42951049915), including twelve core/version/OS jobs,
three desktop jobs and four MAUI builds. This CI uses the starter's pinned .NET 10
framework baseline. The independent .NET 11 app evaluation uses a separate updated
workload set; neither is a reason to disable Xcode validation. Destination GUI/device
verification remains separate from compilation and headless runtime tests.

## Manual acceptance before claiming broader platform support

Install a generated release artifact on the intended OS/device. Create, rename, toggle
and delete tasks; restart and check persistence. Deny then grant permissions, verify UI
updates arrive on the UI thread, close during an in-flight write, and reopen. Use two
physical devices for radio replication; disconnect the network and repeat. Verify cloud
login renewal and Big Peer durability independently with dedicated test credentials.
For AOT/trimming, test the actual release build and serializer metadata on target.

Agent evaluation cases are in [the shared catalog](../skill-context/cases.json). Run
through the existing context harness or a real supported agent host; report host/model,
which references loaded, generated artifact and build/runtime result. Static packaging
and context-budget checks do not certify every AI agent's behavior.

See [independent application evaluation](../../docs/csharp-skill-evaluation.md) for the
.NET 11 projects/tasks exercise and observed guidance corrections.
