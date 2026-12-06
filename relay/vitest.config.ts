import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    // The Worker imports DurableObject from the runtime; under Node a small stand-in takes its place.
    alias: {
      "cloudflare:workers": fileURLToPath(new URL("./test/support/cloudflare-workers.ts", import.meta.url)),
    },
  },
});
