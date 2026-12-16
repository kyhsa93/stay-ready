import { existsSync } from "node:fs";
import { defineConfig } from "vitest/config";
import { fileURLToPath } from "node:url";
const include = ["src/**/*.{test,spec}.{ts,tsx}"];
const api = ["src/app/api.test.ts"];

export default defineConfig({
  resolve: { alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) } },
  test: existsSync(".ui-smoke")
    ? {
        projects: [
          {
            extends: true,
            test: { name: "dom", environment: "jsdom", include, exclude: api },
          },
          { test: { name: "api", environment: "node", include: api } },
        ],
      }
    : { environment: "jsdom", include },
});
