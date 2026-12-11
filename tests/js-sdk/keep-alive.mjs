import { after } from 'node:test';

// Ditto 5.3 native async callbacks do not retain Node's event loop. Keep the
// test process alive while an operation is pending; this is harness-only and
// does not fix the same lifetime issue in an application without active work.
const keepAlive = setInterval(() => {}, 2_147_483_647);
after(() => clearInterval(keepAlive));
