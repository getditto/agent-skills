# Encryption at rest (5.3+)

## Native JavaScript stores

`@dittolive/ditto` 5.3 adds app-supplied encryption at rest for **Node.js, Electron's
main process, and React Native**. It encrypts persisted documents and attachments; it
does not change sync, peer discovery, authorization, or transport encryption. Browser
storage remains memory-only and does not support encryption keys or `Ditto.deleteStore`.

Use the tested [open/reset helpers](../assets/5.3/encryption.ts). The open helper:

1. Loads a fresh `Uint8Array` from application secure storage.
2. Imports exactly 32 bytes with `DittoEncryptionKey.raw(bytes)`; this is raw key import,
   not password derivation.
3. Sets `config.encryptionKey` before `Ditto.open(config)`.
4. Clears the caller's byte array in `finally`, removes the key from the reusable config,
   and awaits `encryptionKey.destroy()` even when opening fails.

An already-open Ditto instance retains the key material it needs. Destroying the imported
handle does not close or decrypt that instance, but the destroyed handle cannot open
another store. `destroy()` is asynchronous and idempotent in 5.3. Use `await key.destroy()`;
`await using` / `Symbol.asyncDispose` is an alternative when the runtime supports it before
SDK import. Do not use synchronous `using` / `Symbol.dispose` for this key.

## Key ownership

Generate keys with a cryptographically secure RNG and persist them **before** opening the
store. Node can use `randomBytes(32)` from `node:crypto`; return a new `Uint8Array` copy
from the secure-storage loader. Electron follows the same model in the main process. React
Native must use platform-backed secure storage (Keychain on Apple platforms; protect the
Ditto key with Android Keystore on Android), not Node crypto or an app config/Expo constant.

Ditto does not generate, store, recover, rotate, or derive this key. Keep it outside the
Ditto persistence directory. Clearing one `Uint8Array` does not erase strings, base64
copies, secure-storage copies, or other buffers. Never log key material; the key object's
`toString()` and `toJSON()` are redacted.

The same key is required after every cold start. Encryption cannot convert an existing
unencrypted store in place, and a key cannot be rotated in place.

## Open failures

Narrow `unknown` with `error instanceof DittoError` and dispatch on `error.code`:

| Code | Meaning and response |
|---|---|
| `encryption/key-required` | Existing store is encrypted but no key was supplied. Load the correct key; the store is unchanged. |
| `encryption/key-invalid` | Wrong key, invalid 32-byte import, or severe encrypted-store corruption. Do not repeatedly wipe on this error. |
| `encryption/key-unexpected` | Existing store is unencrypted but a key was supplied. Omit the key or deliberately reset. |
| `encryption/unsupported-scheme` | Upgrade to a build that supports the store's scheme, or deliberately wipe and re-sync. |
| `encryption/metadata-corrupt` | Encryption metadata is unreadable/inconsistent; preserve evidence, then wipe and re-sync only under the app's recovery policy. |
| `unsupported` | The runtime does not provide native encryption, or the requested native operation is unavailable. |

Opening with a missing/wrong key, or adding a key to an unencrypted store, fails without
converting the existing store. A lost key makes the encrypted local data unrecoverable.

## Deliberate reset

`resetToUnencryptedStore` awaits `ditto.close()`, awaits
`Ditto.deleteStore(databaseID, persistenceDirectory)`, removes `encryptionKey`, and opens
an unencrypted replacement. Release every instance using the directory first. Deletion
permanently loses unsynced changes and resets the local peer identity; use a dedicated
Ditto directory and re-authenticate/re-sync to recover server or peer data. To create an
encrypted replacement instead, delete the closed store and call `openEncryptedStore` with
a newly persisted key.

## Attachments

`await attachment.data()` returns decrypted plaintext bytes for an encrypted native store.
`attachment.copyToPath()` is unavailable for encrypted stores and rejects with
`DittoError` code `unsupported`; read `data()` and deliberately write/export plaintext with
platform APIs if the product requires it. Close every attachment handle after use. Closing
a handle does not delete the stored attachment.

Sources: `@dittolive/ditto@5.3.0-rc.5` `types/ditto.d.ts` and the
[5.3 RC encryption guide](https://ditto-248bc0d1-releases-5-3.mintlify.site/sdk/latest/security/encryption-at-rest).
The Node fixture executes these paths; React Native requires an on-device run.
