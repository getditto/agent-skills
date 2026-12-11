import { spawnSync } from 'node:child_process';
import { readdirSync } from 'node:fs';
const tests = readdirSync(new URL('./ga/', import.meta.url))
  .filter(file => file.endsWith('.test.ts'))
  .map(file => `ga/${file}`);
const result = spawnSync(process.execPath, ['--import', './keep-alive.mjs', '--import', 'tsx', '--test', ...tests], {
  cwd: import.meta.dirname,
  stdio: 'inherit',
  env: { ...process.env, NO_COLOR: 'true', RUST_LOG: 'off' },
});
process.exit(result.status ?? 1);
