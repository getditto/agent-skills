# Synchronization

## CAP-07 Sync subscriptions and sync scopes

Register `sync.registerSubscription(query, args)` to request remote data, and
`store.registerObserver(query, callback, args)` to observe local results. Their argument
orders differ. A local `execute` or observer does not subscribe to remote data.
Retain and cancel both handles. Keep a broad app-owned subscription for long-lived
cached scopes when navigation should not unsubscribe; then call the hook with `sync=false`.
Never use a subscription predicate as the authorization boundary.

Use a subscription-supported SELECT (the starter uses `SELECT * FROM tasks`).
Complex local projections, sorting, aggregation, or joins may need a simpler, broader
sync query. The convenience hook shares one query only when it is valid for both APIs.

### Subscription priority (5.3+)

Pass the third options argument with an exact, case-sensitive
`'High' | 'Normal' | 'Low' | 'Bulk'` value:

```ts
const urgent = ditto.sync.registerSubscription(
  "SELECT * FROM cars WHERE status = :status",
  { status: 'service_due' },
  { priority: 'High' },
);
console.log(urgent.priority); // 'High'
const ordinary = ditto.sync.registerSubscription('SELECT * FROM cars');
console.log(ordinary.priority); // 'Normal'
```

`Normal` is the default for existing and omitted-priority subscriptions. Priority is a
receive-side preference: outgoing changes use the receiving peer's subscription priority.
Ditto Server uploads use `Normal`. It does not guarantee delivery order/time, preempt an
active transfer, prioritize attachments, or provide authorization. Sustained higher-priority
traffic can starve lower priorities; keep `High` narrow and monitor progress through
`documents.per_priority_status` in `system:data_sync_info`.

For identical live queries, the highest requested priority wins while each handle reports
its own priority. A document matching multiple queries can arrive through the highest one.
To change priority, cancel/close the old handle and register a replacement. On 5.3,
`await subscription.close()` both cancels and explicitly releases the handle; `cancel()`
only unregisters it. Other subscriptions remain active.

## CAP-14 Sync status and local commit tracking

`sync.isActive` reports start/stop, not connectivity or remote acknowledgement.
`QueryResult.commitID` is a local commit identifier (`bigint | null`), not a delivered
flag. The JS 5.3 API has no equivalent to the Swift per-query sync-status / local-commit
acknowledgement APIs. Treat this capability as partial; do not invent
`ditto.sync.observeSyncStatus` or `waitForCommit`. Presence can show connections; an
application-level receipt can acknowledge a business workflow if required.

For propagation semantics use `sync-subscriptions`, or
<https://docs.ditto.live/sdk/latest/sync/syncing-data>. For priority details see the
[5.3 RC guide](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/subscription-priority).

Sources: `@dittolive/ditto@5.3.0-rc.5` `types/ditto.d.ts`; the RC fixture executes priority
registration, default inspection, invalid values, cancellation and explicit closure.
