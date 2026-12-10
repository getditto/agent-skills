import type {
  Differ,
  QueryResult,
  StoreObserver,
  SyncSubscription,
} from '@dittolive/ditto';

/** Decodes owned values, then releases the result and every item. */
export async function decodeQueryResult<T, U>(
  result: QueryResult<T>,
  decode: (value: T) => U,
): Promise<U[]> {
  try {
    return result.items.map(item => decode(item.value));
  } finally {
    await result.close();
  }
}

/** Cancels registrations and releases their handles; a Differ is independent. */
export async function closeQueryHandles(
  observer: StoreObserver,
  subscription: SyncSubscription,
  differ?: Differ,
): Promise<void> {
  observer.cancel();
  subscription.cancel();
  await Promise.all([
    observer.close(),
    subscription.close(),
    differ?.close(),
  ]);
}
