import {
  Ditto,
  DittoConfig,
  DittoEncryptionKey,
  init,
  type DittoConfigOptions,
} from '@dittolive/ditto';

export type EncryptedStoreOptions = Omit<DittoConfigOptions, 'encryptionKey'>;

/**
 * Opens a native encrypted store without retaining the imported key handle.
 * The loader must return a fresh, securely stored 32-byte key on every call.
 */
export async function openEncryptedStore(
  options: EncryptedStoreOptions,
  loadKeyBytes: () => Promise<Uint8Array>,
) {
  await init();
  const config = new DittoConfig(options);
  const keyBytes = await loadKeyBytes();
  let encryptionKey: DittoEncryptionKey;
  try {
    encryptionKey = DittoEncryptionKey.raw(keyBytes);
  } finally {
    // raw() copies the bytes. Clear this copy even when validation/import fails.
    keyBytes.fill(0);
  }

  try {
    config.encryptionKey = encryptionKey;
    const ditto = await Ditto.open(config);
    return { ditto, config };
  } finally {
    // The open instance owns the key material it needs. The config must not
    // retain a destroyed handle that cannot be used for a future open.
    delete config.encryptionKey;
    await encryptionKey.destroy();
  }
}

/**
 * Deliberately wipes a closed native store and reopens it without encryption.
 * This loses unsynced changes and resets the local peer identity.
 */
export async function resetToUnencryptedStore(ditto: Ditto, config: DittoConfig) {
  await ditto.close();
  await Ditto.deleteStore(config.databaseID, config.persistenceDirectory);
  delete config.encryptionKey;
  return Ditto.open(config);
}
