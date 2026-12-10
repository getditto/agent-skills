# Ownership and teardown

| Resource | Owner | Release |
|---|---|---|
| Ditto instance | Application/account runtime | `await close()` after application operations finish |
| Store observer | Hook/screen or repository | `cancel()`; on 5.3+, `await close()` to cancel and release the handle |
| Sync subscription | Data scope, possibly shared app scope | `cancel()`; on 5.3+, `await close()` to cancel and release the handle |
| Query result / item | Query or observer callback consumer | On 5.3+, `await result.close()` or `await item.close()` after decoding |
| Differ | Query/observer owner | On 5.3+, `await differ.close()` after in-flight comparisons finish |
| Attachment | Insert/fetch/read task | On 5.3+, `await attachment.close()` after reading/copying/inserting |
| Encryption key import | Startup owner | On 5.3+, `await destroy()` after open succeeds or fails |
| Presence/auth observer | Diagnostics/session | `stop()` |
| Attachment fetcher | Transfer/task | `stop()` if abandoned |
| Data Streams resources | Native RN stream session | Close acceptor, candidates and streams; await graceful stream close when required |

[DittoProvider](../assets/DittoProvider.tsx) borrows the runtime; React effects own
only query handles. The application explicitly owns shutdown. Creating a runtime
inside render starts independent owners and causes `store/persistence-directory-locked`.
Do not add a `useRef` flag to skip Strict Mode's second effect: it conceals cleanup
bugs. Memoize query arguments and keep decoders stable, or every render replaces the
query. Changing account unmounts consumers before closing their owner.

## Explicit 5.3 cleanup

Use [tested cleanup helpers](../assets/5.3/cleanup.ts) for deterministic native resource
release instead of waiting for garbage collection. All listed `close()` methods return
promises; await them before considering cleanup complete. They are idempotent.

- `QueryResult.close()` closes its items. `QueryResultItem.close()` releases one item;
  closing the parent afterwards is safe. Values already extracted from `.value` remain
  usable, but closed results/items cannot be read again.
- A `Differ` retains comparison data independently. Closing results does not close the
  differ, and closing the differ does not close application-owned items. Do not race its
  closure against result processing.
- `Attachment.close()` releases the read handle without deleting stored data. Returned
  bytes and metadata already read remain usable; later `data()`/`copyToPath()` reject.
- `StoreObserver.close()` and `SyncSubscription.close()` cancel the registration and
  release the handle. `cancel()` remains valid when deterministic handle release is not
  needed. Observer closure does not close previously delivered results or a separate
  differ; subscription closure leaves other subscriptions active.
- `DittoEncryptionKey.destroy()` is also asynchronous. An open Ditto owns the key material
  it needs, but a destroyed import cannot be reused by a config. Use `await using`, not
  synchronous `using`, when choosing the disposal protocol.

Observer callbacks are synchronous from TypeScript's perspective. Start asynchronous
result processing with an attached rejection handler, and for `signalNext` observers
signal only after processing and result closure in `finally`. The cross-version provider
uses `cancel()` so it still runs on 5.0–5.2; 5.3-only owners can use `close()` and handle
its promise. Always unmount consumers and drain application work before closing Ditto.

Sources: `@dittolive/ditto@5.3.0-rc.5` `types/ditto.d.ts` and the
[5.3 draft release notes](https://ditto-248bc0d1-releases-5-3.mintlify.site/release-notes).
