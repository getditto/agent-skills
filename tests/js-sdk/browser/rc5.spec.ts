import { test, expect } from '@playwright/test';
// @ts-expect-error Repository helper is JavaScript.
import { loadEnv } from '../../lib/load-env.mjs';
loadEnv();

test('RC5 browser remains memory-only and rejects native encryption, deletion and Data Streams', async ({ page }) => {
  const license = process.env.DITTO_OFFLINE_LICENSE;
  if (!license) throw new Error('Set DITTO_OFFLINE_LICENSE');
  const databaseID = process.env.DITTO_DATABASE_ID ?? '00000000-0000-4000-8000-000000000001';
  await page.goto('/');
  const result = await page.evaluate(async ({ databaseID, license }) => {
    const modulePath = '/browser/rc5.tsx';
    const module = await import(/* @vite-ignore */ modulePath);
    return module.verifyBrowserBoundaries(databaseID, license);
  }, { databaseID, license });
  expect(result).toEqual({ encryption: 'unsupported', dataStreams: 'unsupported', priority: 'High' });
});
