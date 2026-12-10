import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import {
  Differ,
  Ditto,
  DittoAuthenticationLoginError,
  DittoConfig,
  DittoError,
  Logger,
  init,
  isAuthenticationLoginError,
  type LoginResult,
  type SyncSubscriptionPriority,
} from '@dittolive/ditto';
import { decodeQueryResult, closeQueryHandles } from '../.generated/5.3/cleanup';
import { decodeTask, saveTask } from '../.generated/tasks';
// @ts-expect-error Repository helper is JavaScript.
import { loadEnv } from '../../lib/load-env.mjs';

loadEnv();
const license = process.env.DITTO_OFFLINE_LICENSE;
assert.ok(license, 'Set DITTO_OFFLINE_LICENSE in .env or the environment');
const databaseID = process.env.DITTO_DATABASE_ID ?? '00000000-0000-4000-8000-000000000001';
await init();
Logger.enabled = false;
assert.equal(Ditto.VERSION, '5.3.0-rc.5', 'The RC suite must run against the exact requested package');

async function open(path: string) {
  const ditto = await Ditto.open(new DittoConfig(databaseID, { mode: 'smallPeersOnly' }, path));
  ditto.setOfflineOnlyLicenseToken(license!);
  return ditto;
}

test('5.3 subscription priorities, inspection, cancellation and explicit close', async () => {
  const path = await mkdtemp(join(tmpdir(), 'ditto-js-priority-'));
  const ditto = await open(path);
  const handles = [];
  try {
    const priorities: SyncSubscriptionPriority[] = ['High', 'Normal', 'Low', 'Bulk'];
    for (const priority of priorities) {
      const subscription = ditto.sync.registerSubscription(
        'SELECT * FROM tasks WHERE done = :done', { done: false }, { priority },
      );
      handles.push(subscription);
      assert.equal(subscription.priority, priority);
    }
    const defaulted = ditto.sync.registerSubscription('SELECT * FROM tasks');
    handles.push(defaulted);
    assert.equal(defaulted.priority, 'Normal');
    assert.throws(() => ditto.sync.registerSubscription(
      'SELECT * FROM tasks', undefined, { priority: 'high' as SyncSubscriptionPriority },
    ));

    const high = handles[0];
    await high.close();
    await high.close();
    high.cancel();
    assert.equal(high.isCancelled, true);
    assert.equal(ditto.sync.subscriptions.length, 4);
    assert.ok(ditto.sync.subscriptions.some(active =>
      active.queryString === defaulted.queryString));

    defaulted.cancel();
    assert.equal(defaulted.isCancelled, true);
    assert.equal(ditto.sync.subscriptions.length, 3);
    await defaulted.close();
  } finally {
    await Promise.all(handles.map(handle => handle.close()));
    await ditto.close();
    await rm(path, { recursive: true, force: true });
  }
});

test('5.3 explicit result, item, differ, attachment, observer and subscription cleanup', async () => {
  const path = await mkdtemp(join(tmpdir(), 'ditto-js-cleanup-'));
  const ditto = await open(path);
  let observer: ReturnType<Ditto['store']['registerObserver']> | undefined;
  let subscription: ReturnType<Ditto['sync']['registerSubscription']> | undefined;
  let differ: Differ | undefined;
  try {
    subscription = ditto.sync.registerSubscription('SELECT * FROM tasks');
    const write = await saveTask(ditto, { _id: 'one', title: 'Cleanup', done: false });
    assert.notEqual(write.commitID, null);
    await write.close();

    const result = await ditto.store.execute('SELECT * FROM tasks');
    const item = result.items[0];
    const extracted = decodeTask(item.value);
    differ = new Differ();
    assert.deepEqual(differ.diff(result.items).insertions, [0]);
    await item.close();
    await item.close();
    assert.equal(extracted.title, 'Cleanup', 'extracted values outlive their native item');
    assert.throws(() => item.value);
    await result.close();
    await result.close();

    const nextResult = await ditto.store.execute('SELECT * FROM tasks');
    assert.deepEqual(await decodeQueryResult(nextResult, decodeTask), [extracted]);
    assert.throws(() => nextResult.items[0].value);

    const observed = new Promise<string[]>((resolve, reject) => {
      observer = ditto.store.registerObserver('SELECT * FROM tasks', current => {
        decodeQueryResult(current, decodeTask).then(
          rows => resolve(rows.map(row => row.title)),
          reject,
        );
      });
    });
    assert.deepEqual(await observed, ['Cleanup']);
    await closeQueryHandles(observer!, subscription, differ);
    await closeQueryHandles(observer!, subscription, differ);
    assert.equal(observer!.isCancelled, true);
    assert.equal(subscription.isCancelled, true);
    assert.equal(ditto.store.observers.length, 0);
    assert.equal(ditto.sync.subscriptions.length, 0);
    assert.throws(() => differ!.diff([]));

    const attachment = await ditto.store.newAttachment(new Uint8Array([1, 2, 3]), { kind: 'test' });
    const inserted = await ditto.store.execute('INSERT INTO files DOCUMENTS (:file)', {
      file: { _id: 'file', attachment },
    });
    await inserted.close();
    await attachment.close();
    const fileResult = await ditto.store.execute('SELECT * FROM files');
    const token = fileResult.items[0].value.attachment;
    await fileResult.close();
    const fetched = await ditto.store.fetchAttachment(token);
    assert.ok(fetched);
    const bytes = await fetched.data();
    await fetched.close();
    await fetched.close();
    assert.deepEqual(Array.from(bytes), [1, 2, 3]);
    await assert.rejects(fetched.data());
  } finally {
    if (observer && subscription) await closeQueryHandles(observer, subscription, differ);
    else {
      observer?.cancel();
      subscription?.cancel();
      await Promise.all([observer?.close(), subscription?.close(), differ?.close()]);
    }
    await ditto.close();
    await rm(path, { recursive: true, force: true });
  }
});

test('5.3 classified login errors preserve actionable failure and webhook details', () => {
  const rejected = new DittoAuthenticationLoginError(
    'credentials_rejected', 'Rejected by test webhook', '{"reason":"expired"}',
  );
  const result: LoginResult = { clientInfo: rejected.clientInfoJson, error: rejected };
  assert.ok(result.error && isAuthenticationLoginError(result.error));
  assert.equal(result.error.failureCode, 'credentials_rejected');
  assert.equal(result.error.clientInfoJson, '{"reason":"expired"}');
  assert.equal(result.error.code, 'authentication/failed-to-authenticate');

  const retryable = new DittoAuthenticationLoginError('retryable_or_unknown');
  assert.ok(isAuthenticationLoginError(retryable));
  assert.equal(retryable.failureCode, 'retryable_or_unknown');
  assert.equal(retryable.clientInfoJson, null);
  assert.equal(isAuthenticationLoginError(new DittoError('authentication/failed-to-authenticate')), false);
  assert.equal(isAuthenticationLoginError(new Error('other')), false);
});

test('5.3 Data Streams remain unavailable on Node', async () => {
  const path = await mkdtemp(join(tmpdir(), 'ditto-js-node-streams-'));
  const ditto = await open(path);
  try {
    assert.throws(() => ditto.dataStreams, /only in the React Native SDK/);
  } finally {
    await ditto.close();
    await rm(path, { recursive: true, force: true });
  }
});
