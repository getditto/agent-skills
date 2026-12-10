import 'react-native-get-random-values';
import {
  Ditto,
  DittoConfig,
  DittoError,
} from '@dittolive/ditto';
import { openEncryptedStore, resetToUnencryptedStore } from './5.3/encryption';
import { SensorReceiverSession } from './5.3/data-streams';
import config from '../config.local.json';

function check(value: unknown, message: string): asserts value {
  if (!value) throw new Error(message);
}

function hasCode(code: string) {
  return (error: unknown) => error instanceof DittoError && error.code === code;
}

async function rejects(operation: Promise<unknown>, predicate: (error: unknown) => boolean) {
  try { await operation; } catch (error) {
    if (predicate(error)) return;
    throw error;
  }
  throw new Error('Expected native operation to reject');
}

/** Optional real-JSI checks. This is test instrumentation, not starter app UI. */
export async function runRc5NativeProbe(log: (message: string) => Promise<void>) {
  const encryptionPath = 'ditto-ios-rc5-encryption';
  const streamsPath = 'ditto-ios-rc5-streams';
  const storedKey = crypto.getRandomValues(new Uint8Array(32));
  const options = {
    databaseID: config.databaseID,
    connect: { mode: 'smallPeersOnly' as const },
    persistenceDirectory: encryptionPath,
  };
  let ditto: Ditto | undefined;
  await Ditto.deleteStore(config.databaseID, encryptionPath);
  try {
    const opened = await openEncryptedStore(options, async () => new Uint8Array(storedKey));
    ditto = opened.ditto;
    ditto.setOfflineOnlyLicenseToken(config.offlineLicense);
    check(ditto.isEncrypted, 'React Native store is not encrypted');
    const attachment = await ditto.store.newAttachment(new Uint8Array([7, 8, 9]), { kind: 'probe' });
    const inserted = await ditto.store.execute('INSERT INTO files DOCUMENTS (:file)', {
      file: { _id: 'encrypted-native-file', attachment },
    });
    await inserted.close();
    await attachment.close();
    const result = await ditto.store.execute('SELECT * FROM files');
    const token = result.items[0].value.attachment;
    await result.close();
    const fetched = await ditto.store.fetchAttachment(token);
    check(fetched, 'Encrypted attachment unavailable');
    check((await fetched.data()).join(',') === '7,8,9', 'Decrypted attachment bytes differ');
    await rejects(fetched.copyToPath('rc5-plaintext-copy'), hasCode('unsupported'));
    await fetched.close();
    await ditto.close();
    ditto = undefined;

    const reopened = await openEncryptedStore(options, async () => new Uint8Array(storedKey));
    ditto = reopened.ditto;
    const persisted = await ditto.store.execute('SELECT * FROM files');
    check(persisted.items.length === 1, 'Encrypted native store did not reopen');
    await persisted.close();
    ditto = await resetToUnencryptedStore(ditto, reopened.config);
    check(!ditto.isEncrypted, 'Reset store is still encrypted');
    await ditto.close();
    ditto = undefined;
    await log('PASS RC5 native encryption, decrypted attachment, copy rejection, reopen and reset');
  } finally {
    await ditto?.close();
    storedKey.fill(0);
    await Ditto.deleteStore(config.databaseID, encryptionPath);
  }

  const streamDitto = await Ditto.open(new DittoConfig({
    databaseID: config.databaseID,
    connect: { mode: 'smallPeersOnly' },
    persistenceDirectory: streamsPath,
    systemParameters: { ngn_data_streams_enabled: true },
  }));
  let receiver: SensorReceiverSession | undefined;
  try {
    streamDitto.setOfflineOnlyLicenseToken(config.offlineLicense);
    streamDitto.sync.start();
    receiver = new SensorReceiverSession(streamDitto, () => {});
    check(receiver.acceptor.topic === 'sensor_data', 'Data Streams topic mismatch');
    check(receiver.acceptor.reliability === 'reliable', 'Data Streams reliability mismatch');
    receiver.close();
    receiver = undefined;
    await log('PASS RC5 native Data Streams bind/close; no peer transfer claimed');
  } finally {
    receiver?.close();
    streamDitto.sync.stop();
    await streamDitto.close();
    await Ditto.deleteStore(config.databaseID, streamsPath);
  }
}
