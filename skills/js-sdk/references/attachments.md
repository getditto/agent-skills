# Attachments

## CAP-12 Attachments

Create with `await store.newAttachment(bytes, metadata)` or a supported native file
path; metadata is a flat string-to-string map. Insert the Attachment itself as a DQL
argument. Read the resulting token from the document and use
`const fetcher = store.fetchAttachment(token)`; `await fetcher` resolves the data handle
(or null when unavailable/deleted). Keep the fetcher to `stop()` cancelled work.
Use `await attachment.data()` for bytes. The fixture round-trips bytes through a stored
token. Attachment data is fetched separately from document subscription.

On 5.3+, `await attachment.close()` explicitly releases each read handle without deleting
stored data; finish reading, copying, or inserting first. For encrypted Node/Electron/React
Native stores, `await attachment.data()` returns decrypted bytes, while `copyToPath` rejects
with `DittoError` code `unsupported`. Export plaintext only through a deliberate platform
file-writing path. See [encryption](encryption.md).

`copyToPath` is native/Node only and throws in browsers. Native file picker URIs
(`content://`, temporary grants, security-scoped URLs) are not automatically filesystem
paths: resolve/copy into the app sandbox with the platform's file API first, or pass
bytes. Avoid base64-embedding large files inside documents and avoid loading unlimited
attachments into React state. Configure storage cleanup for exported copies separately.

## Sources

Published `@dittolive/ditto@5.2.0` and `5.3.0-rc.5`, `types/ditto.d.ts` (public API
distributions). Examples use the same packages in the executable fixture.
