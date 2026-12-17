import { defineConfig } from "vitest/config";
import { fileURLToPath } from "node:url";
const include = ["src/**/*.{test,spec}.{ts,tsx}"];
const api = ["src/app/api.test.ts", "src/shared/testing/handlers.test.ts"];

export default defineConfig({
  resolve: { alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) } },
  test: {
    projects: [
      {
        extends: true,
        test: { name: "dom", environment: "jsdom", include, exclude: api },
      },
      {
        extends: true,
        test: { name: "api", environment: "node", include: api },
      },
    ],
  },
});
