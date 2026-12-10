// 5.3.0-rc.5 DQL behavior checks; disposable local stores only.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { loadSdk } from './version-shim.mjs';
import { loadEnv } from '../../lib/load-env.mjs';
loadEnv();
const version = '5.3.0-rc.5';
const sdk = await loadSdk(version);
await sdk.init();
assert.equal(sdk.Ditto.VERSION, version);
const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ditto-530-dql-'));
const license = process.env.DITTO_OFFLINE_LICENSE;
assert.ok(license, 'DITTO_OFFLINE_LICENSE is required');
// The RC's native async queries do not keep Node's event loop alive by themselves.
const keepAlive = setInterval(() => {}, 1000);
let ditto;
try {
  ditto = await sdk.Ditto.open(new sdk.DittoConfig({
    databaseID: process.env.DITTO_DATABASE_ID || '00000000-1111-2222-3333-444444444444',
    connect: { mode: 'smallPeersOnly' }, persistenceDirectory: directory,
  }));
  ditto.setOfflineOnlyLicenseToken(license);
  const exec = query => ditto.store.execute(query);
  const rows = async query => (await exec(query)).items.map(item =>
    typeof item.value === 'function' ? item.value() : item.value);
  await exec('ALTER SYSTEM SET dql_strict_mode = false');

  // DQL literals preserve the integer/float distinction that JS numbers do not.
  await exec("INSERT INTO numeric_equality DOCUMENTS ({'_id':'integer','n':1,'nested':[1,{'v':1}],'obj':{'v':1}}), ({'_id':'float','n':1.0,'nested':[1.0,{'v':1.0}],'obj':{'v':1.0}})");
  for (const key of ['n', 'nested', 'obj']) {
    const grouped = await rows(`SELECT ${key} AS key, count(*) AS n FROM numeric_equality GROUP BY ${key}`);
    assert.equal(grouped.length, 1, `${key}: numerically equal values must share one group`);
    assert.equal(grouped[0].n, 2, `${key}: the shared group must contain both documents`);
  }
  const distinct = await rows('SELECT count(DISTINCT n) AS scalars, count(DISTINCT nested) AS arrays, count(DISTINCT obj) AS objects FROM numeric_equality');
  assert.deepEqual(distinct, [{ scalars: 1, arrays: 1, objects: 1 }]);

  await exec("INSERT INTO string_literals DOCUMENTS ({'_id':'one'})");
  const stringValue = async literal => (await rows(`SELECT ${literal} AS actual FROM string_literals`))[0].actual;
  assert.equal(await stringValue("'O''Reilly'"), "O'Reilly");
  assert.equal(await stringValue(String.raw`"O\"Reilly"`), 'O"Reilly');
  await assert.rejects(stringValue(String.raw`"O""Reilly"`),
    'double-quoted strings must not use doubled double quotes');

  // Deprecated spellings remain accepted in 5.3; the preferred forms are explicit.
  assert.equal(await stringValue(String.raw`'\q'`), 'q');
  assert.equal(await stringValue(String.raw`'\\q'`), '\\q');
  assert.equal(await stringValue(String.raw`"O\'Reilly"`), "O'Reilly");
  assert.equal(await stringValue(String.raw`'O\'Reilly'`), "O'Reilly");
  assert.equal(await stringValue('"line\nbreak"'), 'line\nbreak');
  assert.equal(await stringValue(String.raw`"line\nbreak"`), 'line\nbreak');

  console.log('PASS 5.3.0-rc.5: numeric GROUP BY/DISTINCT equality and string literal behavior');
} finally {
  clearInterval(keepAlive);
  await ditto?.close();
  fs.rmSync(directory, { recursive: true, force: true });
}
