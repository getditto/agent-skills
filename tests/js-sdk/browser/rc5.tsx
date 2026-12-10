import {
  Ditto,
  DittoConfig,
  DittoEncryptionKey,
  init,
} from '@dittolive/ditto';

function thrown(operation: () => unknown): unknown {
  try { operation(); } catch (error) { return error; }
  throw new Error('Expected operation to throw');
}

/** Executed in Chromium against the real RC WASM distribution. */
export async function verifyBrowserBoundaries(databaseID: string, license: string) {
  await init({ webAssemblyModule: '/.generated/ditto.wasm' });
  const bytes = new Uint8Array(32);
  const keyError = thrown(() => DittoEncryptionKey.raw(bytes));
  bytes.fill(0);
  if ((keyError as { code?: unknown }).code !== 'unsupported') throw keyError;

  const ditto = await Ditto.open(new DittoConfig({
    databaseID,
    connect: { mode: 'smallPeersOnly' },
    persistenceDirectory: 'rc5-browser-memory-only',
  }));
  try {
    ditto.setOfflineOnlyLicenseToken(license);
    if (ditto.isEncrypted) throw new Error('Browser store unexpectedly encrypted');
    const streamError = thrown(() => ditto.dataStreams);
    if (!String(streamError).includes('only in the React Native SDK')) throw streamError;
    const subscription = ditto.sync.registerSubscription(
      'SELECT * FROM tasks', undefined, { priority: 'High' },
    );
    if (subscription.priority !== 'High') throw new Error('Browser priority mismatch');
    await subscription.close();
    await assertUnsupportedDelete(databaseID);
    return { encryption: 'unsupported', dataStreams: 'unsupported', priority: 'High' };
  } finally {
    await ditto.close();
  }
}

async function assertUnsupportedDelete(databaseID: string) {
  let error: unknown;
  try {
    await Ditto.deleteStore(databaseID, 'rc5-browser-memory-only');
  } catch (caught) { error = caught; }
  if ((error as { code?: unknown } | undefined)?.code !== 'unsupported') throw error;
}
