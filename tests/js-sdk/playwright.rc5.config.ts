import { defineConfig } from '@playwright/test';
export default defineConfig({
  testDir: './browser', testMatch: 'rc5.spec.ts', timeout: 30000, workers: 1,
  use: { baseURL: 'http://127.0.0.1:4180', trace: 'off' },
  webServer: { command: 'npx vite --host 127.0.0.1 --port 4180 --strictPort', url: 'http://127.0.0.1:4180', reuseExistingServer: false },
});
