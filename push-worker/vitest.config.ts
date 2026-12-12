import { defineConfig } from "vitest/config";

// Plain vitest (Node WebCrypto + mocked fetch): the handler, auth,
// geohash and rate-limit policy have no Workers-runtime imports,
// so no miniflare/pool is needed. The one Workers-only file
// (src/durableObject.ts) is a thin SQLite shell over the tested
// policy in src/rateLimit.ts and is exercised at deploy time.
export default defineConfig({
  test: {
    include: ["test/**/*.test.ts"],
  },
});
