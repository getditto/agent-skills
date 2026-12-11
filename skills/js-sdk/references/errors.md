# Error handling

## CAP-16 Error handling

Await store promises and catch `unknown`; narrow with `error instanceof DittoError`
when dispatching on SDK `code`. Do not parse English error messages for program logic.

| Symptom/code | Response |
|---|---|
| `authentication/expiration-handler-missing` | Await handler installation before sync.start. |
| `authentication/failed-to-authenticate` in `LoginResult.error` | On 5.3+, use `isAuthenticationLoginError(error)` before reading classified details. |
| `store/persistence-directory-locked` | Find the second owner; stop/close it, preserve the store. |
| `encryption/key-required` / `key-invalid` / `key-unexpected` | Follow the typed [encryption recovery table](encryption.md); do not silently wipe. |
| Invalid DQL / missing parameter | Fix query/arguments; don't retry deterministic errors. |
| Login resolves with `result.error` | Show authentication failure and use bounded session retry. |
| JS module loads but native module is missing | Rebuild native binary with autolinking; Expo Go cannot load it. |
| Browser WASM fetch/compile fails | Check version-matched WASM URL, MIME, CORS and CSP. |
| Process abort before JS catch | Inspect native startup environment/logs; JS cannot catch a native abort. |
| Node 22 exits with an unsettled 5.3.0 store promise after sync stops | Observed when no referenced handle remains; keep the process alive with application work and verify the SDK fix before relying on pending native async operations. The repository test launcher uses a scoped keep-alive only to execute its assertions. |

### Classified login failures (5.3+)

`auth.login()` still resolves a `LoginResult`; inspect `result.error`. When
`isAuthenticationLoginError(result.error)` is true, the error remains a `DittoError` with
code `authentication/failed-to-authenticate` and adds:

- `failureCode: 'credentials_rejected'`: obtain a new token or correct authentication
  configuration; do not immediately retry the same rejected credentials.
- `failureCode: 'retryable_or_unknown'`: a later bounded retry may succeed.
- `clientInfoJson: string | null`: optional raw webhook JSON. Absent information is `null`;
  JSON null is the string `'null'`. Treat it as untrusted data and avoid logging secrets.

The type guard works across SDK copies, so prefer it over constructor identity. Other
failures remain plain `DittoError`s. `LoginResult.clientInfo` can also contain webhook JSON
on success or failure. The fixture tests the real error class and guard, not a live webhook;
server classification requires an integration test against the configured auth service.

A development host setting `NO_COLOR=1` caused a native 5.2.0 logger startup abort in
this fixture. Its launcher normalizes this boolean to `true` before loading the native
module. Keep this test-environment issue distinct from application error handling.

Sources: `@dittolive/ditto@5.3.0` `types/ditto.d.ts` and the
[5.3 release notes](https://docs.ditto.live/release-notes).
