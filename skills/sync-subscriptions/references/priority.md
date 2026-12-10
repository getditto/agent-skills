# Subscription priority

Subscription priority is available in **Ditto SDK 5.3.0 and later**. It lets each
receiving peer express the relative urgency of its subscriptions. Language-specific
registration syntax belongs to each SDK skill; this file owns the sync semantics.
5.3 RC guide: <https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/subscription-priority>.

## Contents

- [Choose a level](#choose-a-level)
- [Preference, not an ordering guarantee](#preference-not-an-ordering-guarantee)
- [Monitor each priority](#monitor-each-priority)

## Choose a level

The preference order is:

| Priority | Use for |
|---|---|
| `High` | A small set of time-sensitive, operational data |
| `Normal` | Ordinary application data; the default |
| `Low` | Background updates that can wait |
| `Bulk` | Large historical or analytical datasets that yield to all other data |

Omitting priority selects `Normal`. Existing subscriptions and peers that do not
request a priority therefore retain normal-priority behavior.

Priority is **receiver-controlled**. A sending peer favors changes according to the
receiving peer's subscriptions; setting a priority on a local subscription does not
prioritize that peer's uploads to every other peer. Ditto Server does not express
separate priorities, so uploads to Ditto Server use `Normal`.

## Preference, not an ordering guarantee

Priority affects scheduling when changes compete for bandwidth. It does not guarantee
delivery time or ordering:

- A transfer already in progress finishes before newly available higher-priority data
  takes its turn. Changing priority does not interrupt that transfer.
- Attachment downloads are not prioritized by subscriptions.
- Changes committed in one transaction can become visible at different times when
  different subscriptions assign them different priorities. Do not rely on cross-priority
  transactional visibility on the receiver.
- Sustained higher-priority traffic can starve lower priorities indefinitely under the
  default policy. Keep `High` narrow and investigate missing background progress rather
  than promoting every subscription.

A document matching multiple subscriptions can arrive through a higher-priority one.
When live subscriptions use the identical query, synchronization uses the highest
requested priority; each handle still reports its own requested priority. Cancelling the
highest-priority handle leaves the remaining registrations in effect.

To change priority, cancel the old registration and register a replacement with the new
priority. Retain and eventually cancel the replacement using the SDK's ownership rules.
Avoid frequent replacement: registration changes still make the mesh re-evaluate demand.

## Monitor each priority

In 5.3.0+, query the `documents.per_priority_status` object in
`system:data_sync_info` to inspect progress independently for each known priority on a
peer connection. Keys are lowercase: `high`, `normal`, `low`, and `bulk`. The object and
individual entries may be absent.

```sql
SELECT _id, documents.per_priority_status
FROM system:data_sync_info
```

With strict mode enabled, declare the virtual collection inline:
`SELECT * FROM COLLECTION system:data_sync_info (documents MAP)`. This collection is
local-only; do not register a sync subscription for it. Observers are change-driven, not
fixed-interval timers.

```json
{
  "_id": "peer-123",
  "documents": {
    "synced_up_to_local_commit_id": 1500,
    "last_update_received_time": 1703123456000,
    "per_priority_status": {
      "high": {
        "synced_up_to_local_commit_id": 1700,
        "last_update_received_time": 1703123456000
      },
      "low": {
        "synced_up_to_local_commit_id": 1500,
        "last_update_received_time": 1703123454000
      }
    }
  }
}
```

Each present entry contains:

- `synced_up_to_local_commit_id`: outgoing progress through local commits for that
  priority, according to the receiving peer's eligible subscription demand. `-1` means
  unknown.
- `last_update_received_time`: last known incoming update time for that priority, in
  milliseconds since the Unix epoch. `-1` means unknown; a timestamp alone does not prove
  that downloads completed.

The aggregate `documents.synced_up_to_local_commit_id` is the minimum across **known**
priority cursors, excluding unknown cursors; if none is known, the session cursor is
used. It does not establish completion at every priority. The aggregate
`documents.last_update_received_time` is the latest known per-priority reception time,
so recent high-priority traffic can make it look fresh while lower priorities stall.

5.3 RC monitoring guide: <https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/sync/monitoring-progress-per-priority>.
For the collection's query and strict-mode rules, see
<https://docs.ditto.live/sdk/latest/sync/monitoring-sync-status#basic-queries>.
