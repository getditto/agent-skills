// runner/version-shim.mjs
import { createRequire } from "node:module";
import path from "node:path";

export async function loadSdk(version) {
  if (!["4.14.6", "5.0.3", "5.1.0", "5.2.0", "5.3.0-rc.5"].includes(version)) {
    throw new Error(`Unsupported DITTO_SDK_VERSION: ${version}. Supported: 4.14.6, 5.0.3, 5.1.0, 5.2.0, 5.3.0-rc.5`);
  }
  const sdkRoot = path.resolve(import.meta.dirname, "..", "sdks", `v${version}`);
  const requireFromSdk = createRequire(path.join(sdkRoot, "package.json"));
  const sdkPath = requireFromSdk.resolve("@dittolive/ditto");
  return await import(sdkPath);
}
