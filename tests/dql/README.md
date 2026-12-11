# DQL Skill Tests

Automated tests that run every DQL example query in the `ditto-dql` skill against actual Ditto Node SDK installations. The harness proves that every documented query works on the SDK version it claims to support, and that the version-availability tags are honest.

## Current status

| SDK | PASS | PASS-AS-EXPECTED-FAIL | FAIL | FAIL-ASSERTION | BROKEN-EVERYWHERE |
|---|---|---|---|---|---|
| `@dittolive/ditto@4.14.6` | 205 | 53 | 0 | 0 | 0 |
| `@dittolive/ditto@5.0.3`  | 222 | 36 | 0 | 0 | 0 |
| `@dittolive/ditto@5.1.0`  | 252 | 6  | 0 | 0 | 0 |
| `@dittolive/ditto@5.2.0`  | 252 | 6  | 0 | 0 | 0 |
| `@dittolive/ditto@5.3.0` | 252 | 6 | 0 | 0 | 0 |

Catalog size: **258 entries** (plus 18 ignored) extracted from `skills/write-dql/**/*.md`, covering two datasets: `movies-pedagogical` (194 docs) and `retail-1k` (4,859 docs across 8 collections — from the dql-metrics `retail-joins-1k` benchmark fixture).

Each version also runs `runner/functions.mjs`: **73 representative function cases**,
one for each name in the documented alphabetical index, including the seven aggregate
names. These use a dedicated three-document collection and explicit result assertions;
clock/request timestamps use bounded-time or format checks. Every query has a `FROM`
clause. A coverage check fails if the index gains a name without a corresponding
probe or a probe stops calling its named function. This supplements the query catalog;
it does not exhaust every function overload, null combination or input edge case.
The 5.3 GA run also executes `runner/sdk53.mjs`, covering numeric equality in scalar
and nested `GROUP BY`/`DISTINCT` expressions and the new/deprecated string-literal forms.

**Strict-mode baseline:** the runner sets `ALTER SYSTEM SET dql_strict_mode = false` at startup and re-asserts it before every catalog entry, matching the skill's documented assumption (lenient mode on every peer — the 5.x default and the 4.x migration target). On 4.14.6 this flips the peer off its strict factory default; the catalog's own `ALTER SYSTEM` examples can therefore not leak flag state into neighboring entries.

## How it works

1. **Extraction.** `scripts/extract-queries.mjs` walks every `.md` file under `skills/write-dql/`, pulls every ` ```sql ` code block, and emits a draft catalog entry per query. Each entry has a content-addressed ID — see **Entry IDs** below. It also writes `catalog/blocks.json` (every block, including ignored ones) and stashes the curated catalog's `expect` goldens into `catalog/goldens.json` before overwriting it.

2. **Curation.** `scripts/curate-catalog.mjs` splits multi-statement blocks (paren-depth aware, so subqueries aren't chopped), substitutes concrete values for `:param` placeholders, marks version-gated features with `availableIn`, strips statement-terminator semicolons (the SDK takes exactly one statement, no `;`), ignores `SELECT`s with no top-level `FROM` clause, and applies the manual decisions in `catalog/overrides.json` — version corrections for features the tested SDKs don't actually ship, plus ignores with reasons. It re-attaches the stashed goldens by ID and prunes ignore entries whose block no longer exists.

3. **Transformation.** `scripts/transform-dataset.mjs` reads the real `~/Developer/dql-metrics/benchmarks/skills-test/movies.ndjson`, strides across it for an even era distribution, and writes 194 pedagogical-schema docs to `fixtures/movies-pedagogical.ndjson`. This is committed to the repo. The `fixtures/retail/*.ndjson` files come from the dql-metric's `retail-joins-1k` benchmark suite (committed as-is) and are seeded alongside the movies data by `seed-store.mjs`.

4. **Execution.** `runner/run.mjs` (one invocation per SDK version) opens a Ditto Small Peer using the version-shim, seeds the movies dataset, and runs every catalog entry as `[preQueries], query, [postQueries]`. Results are classified and written to `results/<version>.json`. The 5.3 GA runners hold a referenced timer because that GA's native async queries do not keep Node's event loop alive by themselves.

5. **Reporting.** `scripts/report.mjs` produces a unified pass/fail table across versions.

## Entry IDs

An entry's ID is `sk_<file-slug>_<sha1(repo-relative-path + normalized-sql + occurrence)>`, where *normalized* means `--` comments stripped (quote-aware) and whitespace runs collapsed, and *occurrence* disambiguates byte-identical queries within one file.

**Within one source file, an ID changes when the normalized statement or its duplicate occurrence changes.** Moving a block to another file also changes its ID: migrate every golden, version override and ignore key before regenerating. Editing prose above a block, reflowing or reindenting the SQL, and rewording a `--` comment all leave IDs untouched. That matters because `ignore.json`, `ignore-reasons.json`, `overrides.json` and `goldens.json` are all keyed by ID — under the previous scheme, which hashed `(file, line, raw sql)`, inserting a paragraph silently re-keyed every entry below it, orphaning its override and dropping its assertions with no error anywhere.

Consequences worth knowing:

- **Editing docs is safe.** Add prose, reflow blocks, reword comments freely; `npm run extract && node scripts/curate-catalog.mjs` is a no-op on IDs.
- **Changing a query is a deliberate re-key.** The entry gets a new ID and loses its golden — which is correct, since the expected result may have changed. Re-capture with `node runner/run.mjs --capture-expected`.
- **Don't hand-edit IDs.** If you need to re-key, regenerate; the pipeline is lossless in both directions.
- **`blocks.json` and `goldens.json` are generated.** Commit them: curation needs `blocks.json` to tell an orphaned ignore from a live one, and `goldens.json` is what survives an extract.

## Supported versions

- `@dittolive/ditto@4.14.6` (LTS)
- `@dittolive/ditto@5.0.3`
- `@dittolive/ditto@5.1.0` (JOINs, composite indexes, RETURNING, ADVISE)
- `@dittolive/ditto@5.2.0` (mutation, planner and diagnostics fixes)
- `@dittolive/ditto@5.3.0` (string-literal, numeric-equality and correctness changes)

The 4.14.6 directory is a **Node-only fixture**. Its `.npmrc` disables automatic peer
installation, preventing unused React Native/Expo applications and their dependencies
from entering the test tree. The remaining `fast-uri`, `glob`, `minimatch` and `uuid`
overrides select audited security fixes. These settings are specific to this fixture;
they are not installation guidance for React Native apps. Use `npm ci` to reproduce the
reviewed lockfile. `scripts/check-dependency-age.py` enforces the 72-hour release policy
for third-party packages; Ditto SDK packages are exempt so new releases can be tested
immediately, but their registry identity and integrity are still verified.

Each SDK lives in its own `node_modules` tree under `sdks/v<version>/` because they cannot coexist in the same Node process (objc class conflict on macOS, and APIs differ enough that one shim wouldn't suffice anyway).

## Status semantics

| Status | Meaning |
|---|---|
| `PASS` | Query ran without error and any `expect` assertions held. |
| `PASS-AS-EXPECTED-FAIL` | Query errored as expected — either `expectError: true` or `availableIn` doesn't include the running version. |
| `PASS-UNEXPECTED-ON-VERSION` | Query passed on a version it's tagged as unavailable for. **Action:** update `availableIn` to include that version. |
| `FAIL` | Query errored unexpectedly. Either the documented query is broken, the SDK rejects it, or the catalog has a bug. |
| `FAIL-ASSERTION` | Query ran but row count or first-row check disagreed with `expect`. Usually golden drift. |
| `FAIL-UNEXPECTED-PASS` | Query was marked `expectError: true` but the SDK accepted it. **Action:** flip `expectError` to `false`. |
| `BROKEN-EVERYWHERE` | Entry is tagged `availableIn: []` — it runs on **no** supported SDK — and no `unavailableReason` justifies that. A documented example that works nowhere is a documentation defect, so this **fails the run**. **Action:** fix the example, or, if it is deliberately illustrating an unsupported construct (a Big-Peer-only statement, or a "this is rejected" example), add an entry to `overrides.json` → `unavailableReason` saying so. |

### Why `BROKEN-EVERYWHERE` exists

`availableIn: []` used to be reported as `PASS-AS-EXPECTED-FAIL`, which meant a
documented example that failed on every supported SDK counted toward a clean
scoreboard. Two real documentation defects were sitting behind that status when
it was introduced (a `PN_COUNTER` declaration shown as canonical syntax, and an
`XOR` row that claimed 4.14.x support). Requiring an explicit
`unavailableReason` keeps the legitimately-unavailable cases — Big-Peer-only
statements, deliberate negative examples — passing, while surfacing anything
that is broken by accident.

## Setup

### Requirements

- Node 24+ (required by the GitHub Actions matrix; Node 20 is deprecated as of June 2026)
- A Ditto offline license token — put `DITTO_OFFLINE_LICENSE` in the **repo-root `.env`** (`cp .env-sample .env`, gitignored) or export it in your shell; CI uses a repo secret. `DITTO_DATABASE_ID` is optional (harness defaults to the offline-playground zero UUID)
- macOS or Linux (the SDK ships native binaries for both)

Both test runners auto-load the repo-root `.env`; variables already set in the environment always win.

### One-time

```bash
cd tests/dql

# Install all isolated SDK trees
(cd sdks/v4.14.6 && npm ci)
(cd sdks/v5.0.3 && npm ci)
(cd sdks/v5.1.0 && npm ci)
(cd sdks/v5.2.0 && npm ci)
(cd sdks/v5.3.0 && npm ci)

# Transform the real movies dataset to pedagogical schema (committed; only re-run if source changes)
npm run transform
```

## Running the tests

```bash
# All five versions (license picked up from repo-root .env)
npm test

# Single version (v52/v53 also run their dedicated regression assertions)
npm run test:v53
npm run test:v52
npm run test:v51
npm run test:v5
npm run test:v4

# Pretty report after a run
npm run report

# Fast function-index coverage check (no SDK or license required)
npm run check:function-coverage

# Function semantics only, on a selected installed SDK
DITTO_SDK_VERSION=5.2.0 node runner/functions.mjs

# Capture expected outputs after content changes (rebuilds catalog goldens)
for v in 4.14.6 5.0.3 5.1.0 5.2.0 5.3.0; do
  DITTO_SDK_VERSION=$v node runner/run.mjs --capture-expected
done
node scripts/merge-captured.mjs

# Stop on first failure
npm run test:v5 -- --fail-fast
```

## Adding a new query to the skill

1. Add the ` ```sql ` block to the appropriate file under `skills/write-dql/`.
2. Regenerate: `node scripts/extract-queries.mjs && node scripts/curate-catalog.mjs` — your new query appears in `catalog/catalog.json` with a new hash ID.
3. Run the harness: `npm test`. If your new query passes on the SDK version(s) you intended, you're done.
4. If it errors:
   - Documented query is wrong → fix the skill markdown.
   - Query is genuinely version-gated → add its ID to `catalog/overrides.json` under `availableIn` (use `[]` for documented-but-unshipped features).
   - Query is illustrative-only (not meant to be executed) → add its ID and a reason to `catalog/overrides.json` under `ignore`.

## Layout

```
tests/dql/
├── README.md                              this file
├── package.json                           top-level scripts (extract, transform, test, report)
├── .gitignore                             results/, node_modules/, .ditto/
├── catalog/
│   ├── catalog.json                       258 curated entries
│   ├── overrides.json                     manual version / ignore decisions, applied by curation
│   ├── ignore.json                        generated: IDs intentionally skipped
│   ├── ignore-reasons.json                generated: why each is ignored
│   ├── blocks.json                        generated: every sql block (id/file/line), incl. ignored
│   ├── goldens.json                       generated: captured assertions, survives re-extraction
│   └── schema-mapping.json                pedagogical-schema mapping from the real dataset
├── scripts/
│   ├── extract-queries.mjs                markdown → catalog draft
│   ├── curate-catalog.mjs                 pre/post queries, param substitution
│   ├── transform-dataset.mjs              real ndjson → pedagogical ndjson (one-time)
│   ├── seed-store.mjs                     load fixture into a Ditto Store
│   ├── merge-captured.mjs                 merge --capture-expected outputs into catalog
│   └── report.mjs                         pretty report across versions
├── runner/
│   ├── run.mjs                            main runner (one version per invocation)
│   ├── functions.mjs                      all indexed names: semantic probes + coverage check
│   ├── sdk53.mjs                          5.3 numeric-equality and string-literal probes
│   ├── version-shim.mjs                   loads @dittolive/ditto from versioned tree
│   └── assertions.mjs                     rowCount + firstRow checks
├── fixtures/
│   ├── movies-pedagogical.ndjson         194 docs spanning 1893–2002 (committed)
│   └── retail/*.ndjson                   8 collections, ~4.9k docs (committed, from dql-metrics retail-joins-1k)
├── sdks/
│   ├── v4.14.6/                           isolated node_modules
│   ├── v5.0.3/                            isolated node_modules
│   ├── v5.1.0/                            isolated node_modules
│   ├── v5.2.0/                            isolated node_modules
│   └── v5.3.0/                       isolated node_modules
└── results/                               generated, gitignored
    ├── 4.14.6.json
    ├── 5.0.3.json
    ├── 5.1.0.json
    ├── 5.2.0.json
    ├── 5.3.0.json
    └── report.json
```

## CI

`.github/workflows/dql-skill-tests.yml` runs the matrix on macOS for every PR touching `skills/write-dql/`, `tests/dql/`, or the workflow itself. Requires the `DITTO_OFFLINE_LICENSE` repo secret.

## Caveats

- **Golden conservatism.** `merge-captured.mjs` only writes assertions that cannot be flaky: `rowCount` is recorded only when every supported SDK version that ran the query agrees on it; `firstRow` only when it is byte-identical across versions *and* the query has an `ORDER BY`. EXPLAIN/PROFILE output is never asserted.
- **Dataset stability.** Some queries (especially those filtering on `imdb.votes`-derived `box_office_millions`) depend on the fixture's exact contents. If `fixtures/movies-pedagogical.ndjson` is regenerated, expected row counts may drift; re-run `--capture-expected` and review the diff.
- **First-row assertions are sparse.** We removed `firstRow` from entries where it was unstable across runs (JSON deep-equality on rows with floats, MAP fields, attachment blobs). Most entries only assert `rowCount`.
- **Genuinely unavailable features are expected-fail.** `catalog/overrides.json` tags documented-but-unshipped features with `availableIn: []` (e.g. `XOR`, multi-id SELECT `USE IDS`, `TOMBSTONE ... RETURNING`, directive+subquery combos), so those queries count as PASS-AS-EXPECTED-FAIL until the SDK ships them. `DO MERGE` is supported on every tested line as an alias for `DO UPDATE`. v5.1.0 features (JOINs, composite indexes, `RETURNING`, `ADVISE`) are documented, tested, and green.
- **Some queries have no FROM clause.** Many function examples illustrate expressions standalone (e.g., `SELECT duration_cast('2h22m', 'seconds')`). DQL requires a FROM clause, so curation ignores these blocks. `runner/functions.mjs` independently invokes every indexed function against a seeded collection; standalone examples are not claimed as executed catalog entries.

## What gets tested (and what doesn't)

**Tested:** every SELECT shape, every INSERT/UPDATE/EVICT/TOMBSTONE/DELETE variant we document, every function in `references/functions.md`, every operator with a concrete example, every CRDT type with a working example, the planner directives and EXPLAIN output shape (via `#profile`).

**Not tested:**
- Subscriptions (require a live mesh) — covered by `Store.execute` only
- Big-Peer-only flows (`SYNC CONTEXT (PEERS WHERE ...)`)
- Attachment binary upload/download (the attachment ID in the inline INSERT is a placeholder)
- Multi-peer replication (the runner uses one Small Peer)
- Parameterized queries (the runner doesn't bind `:param` at runtime — they get substituted during curation)
