# Idiomatic C# without invented APIs

Source: published Ditto 5.2.0 Store/query-result signatures and executable fixtures.
## Language version

Use the newest C# the target framework supports. Leave `LangVersion` unset: the SDK then
selects the default for that framework, which is its newest supported version (C# 14 on
.NET 10, C# 12 on .NET 8). Do not set `latest` or `preview`, which can enable features
the target runtime does not support, and do not pin an older version out of habit.

The one exception is .NET Framework, which supports only C# 7.3. The WinForms starter
is C# 7.3 for all of its targets (net48, net481 and net10.0-windows), so one source set
builds everywhere; its shared code is [common-legacy](../assets/common-legacy/TaskStore.cs).
The Console, Avalonia, Uno and MAUI starters use the modern, nullable-annotated
[shared adapter](../assets/common/TaskStore.cs) with the same public API.

The examples in these references use C# 12 (.NET 8 and later). For .NET Framework,
adapt them: spell out `new Dictionary<string, object>` instead of `new()`, replace
`[.. items]` with `.ToList()`, use `using (...) { }` blocks instead of `using var`,
classes instead of records, block-scoped namespaces and no nullable annotations.

| C# form | Guidance |
|---|---|
| Dictionary initializers | Use Dictionary<string,object> for ExecuteAsync bindings; nested dictionaries/lists represent documents |
| Anonymous objects | On v5 only, some observer/subscription overloads accept object (4.14.x has dictionary overloads only); ExecuteAsync never does. Prefer explicit dictionaries across all three |
| POCO / record | Deserialize item.JsonString using System.Text.Json and map _id with JsonPropertyName. For writes, use a DTO ToDittoDictionary() method for direct binding (including DittoAttachment, byte[] and tight loops), or INSERT ... DOCUMENTS (deserialize_json(:json)) with JsonSerializer.Serialize(dto) when simpler mapping matters more |
| Nullable references | An application/compiler feature, not an SDK null-safety guarantee; validate external document fields |
| LINQ Select/Where | Runs over local managed results; it does not translate to DQL or create a subscription |
| Task / async-await | Await SDK tasks; avoid sync-over-async on the UI thread |
| using / using var | Disposes supported handles/results; on tested 5.0.4–5.2.0 releases, explicit observer/subscription Cancel is still required before Dispose |
| await using | Use for an application IAsyncDisposable adapter if provided, not directly for Ditto |
| IAsyncEnumerable | No SDK ObserveAsync enumerable API exists; prefer the Task-based observer overload with explicit backpressure rather than copying a channel adapter |
| Events / ICommand | Keep framework event handlers thin; route work into Task-returning service/view-model methods |
| DI | Own an initialized service at app/host scope; do not block an async open in a synchronous factory |

## Serialization boundaries

Use stable string IDs, or deliberately handle the actual supported document-ID type.
Do not use `ToString()` as a universal lossless conversion. Query-result numeric CLR
types can differ from the type originally supplied; use checked/range-aware conversion.
Null and missing fields are different cases. Validate nested structures before casting.

For portable GUID/time values, explicitly write Guid.ToString("D") and
DateTimeOffset.ToString("O") and parse them at the boundary. Tests on Ditto 5.0.4–5.2.0 prove those
representations round-trip. Do not imply the SDK automatically preserves every CLR
numeric/date type or arbitrary JsonElement. For exact decimal money, choose a tested
representation such as integer minor units or invariant decimal strings; do not promise
lossless decimal-to-double conversion. Before 5.1.0, DateTimeOffset/DateOnly/TimeOnly arguments were
stored as empty objects and decimal as a CBOR decimal-fraction array (SDKS-3538); data
written by older apps may contain those shapes. Arbitrary binary values and attachments are
separate concepts; use the documented EJSON/attachment representation for the task.

## Async enumeration

The .NET SDK does not expose observers as `IAsyncEnumerable`. Use the Task-based
`RegisterObserver` overload so Ditto waits for consumer processing before delivering the
next result. A first-class Flow/stream-style API should be provided by the SDK; this skill
does not supply a channel adapter that could request results faster than its consumer
processes them.
