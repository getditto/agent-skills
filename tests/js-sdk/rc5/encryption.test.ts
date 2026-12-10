import assert from 'node:assert/strict';
import { test } from 'node:test';
import { randomBytes } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import {
  Ditto,
  DittoConfig,
  DittoEncryptionKey,
  DittoError,
  Logger,
  init,
} from '@dittolive/ditto';
import { openEncryptedStore, resetToUnencryptedStore } from '../.generated/5.3/encryption';
import { decodeQueryResult } from '../.generated/5.3/cleanup';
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

function hasCode(code: string) {
  return (error: unknown) => error instanceof DittoError && error.code === code;
}

test('Node encryption: secure 32-byte key, reopen, errors, attachments and deliberate reset', async () => {
  const path = await mkdtemp(join(tmpdir(), 'ditto-js-encryption-'));
  const storedKey = randomBytes(32);
  const options = { databaseID, connect: { mode: 'smallPeersOnly' as const }, persistenceDirectory: path };
  const loadKeyBytes = async () => new Uint8Array(storedKey);
  let ditto: Ditto | undefined;
  try {
    const opened = await openEncryptedStore(options, loadKeyBytes);
    ditto = opened.ditto;
    ditto.setOfflineOnlyLicenseToken(license!);
    assert.equal(ditto.isEncrypted, true);
    assert.equal(opened.config.encryptionKey, undefined);
    const write = await saveTask(ditto, { _id: 'secret', title: 'Encrypted', done: false });
    await write.close();

    const attachment = await ditto.store.newAttachment(new Uint8Array([4, 5, 6]), { kind: 'secret' });
    const inserted = await ditto.store.execute('INSERT INTO files DOCUMENTS (:file)', {
      file: { _id: 'encrypted-file', attachment },
    });
    await inserted.close();
    await attachment.close();
    const files = await ditto.store.execute('SELECT * FROM files');
    const token = files.items[0].value.attachment;
    await files.close();
    const fetched = await ditto.store.fetchAttachment(token);
    assert.ok(fetched);
    assert.deepEqual(Array.from(await fetched.data()), [4, 5, 6]);
    await assert.rejects(fetched.copyToPath(join(path, 'plaintext-copy')), hasCode('unsupported'));
    await fetched.close();
    await ditto.close();
    ditto = undefined;

    await assert.rejects(
      Ditto.open(new DittoConfig(options)),
      hasCode('encryption/key-required'),
    );
    await assert.rejects(
      openEncryptedStore(options, async () => new Uint8Array(32)),
      hasCode('encryption/key-invalid'),
    );

    const reopened = await openEncryptedStore(options, loadKeyBytes);
    ditto = reopened.ditto;
    assert.equal(ditto.isEncrypted, true);
    const tasks = await ditto.store.execute('SELECT * FROM tasks');
    assert.deepEqual(await decodeQueryResult(tasks, decodeTask), [
      { _id: 'secret', title: 'Encrypted', done: false },
    ]);

    ditto = await resetToUnencryptedStore(ditto, reopened.config);
    assert.equal(ditto.isEncrypted, false);
    const empty = await ditto.store.execute('SELECT * FROM tasks');
    assert.deepEqual(await decodeQueryResult(empty, decodeTask), []);
    await ditto.close();
    ditto = undefined;

    await assert.rejects(
      openEncryptedStore(options, loadKeyBytes),
      hasCode('encryption/key-unexpected'),
    );
  } finally {
    await ditto?.close();
    storedKey.fill(0);
    await rm(path, { recursive: true, force: true });
  }
});

test('Node encryption validates key length and awaits idempotent asynchronous disposal', async () => {
  const path = await mkdtemp(join(tmpdir(), 'ditto-js-key-disposal-'));
  const shortKey = new Uint8Array(31);
  try {
    assert.throws(() => DittoEncryptionKey.raw(shortKey), hasCode('encryption/key-invalid'));
    shortKey.fill(0);

    const bytes = randomBytes(32);
    const key = DittoEncryptionKey.raw(new Uint8Array(bytes));
    bytes.fill(0);
    assert.equal(key.toString(), 'DittoEncryptionKey(<redacted>)');
    assert.equal(key.toJSON(), 'DittoEncryptionKey(<redacted>)');
    const first = key.destroy();
    assert.ok(first instanceof Promise);
    await first;
    await key.destroy();
    await key[Symbol.asyncDispose]();

    const config = new DittoConfig({
      databaseID,
      connect: { mode: 'smallPeersOnly' },
      persistenceDirectory: path,
      encryptionKey: key,
    });
    await assert.rejects(Ditto.open(config));
  } finally {
    await rm(path, { recursive: true, force: true });
  }
});
