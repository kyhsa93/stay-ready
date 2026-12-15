import next from "eslint-config-next/core-web-vitals";
import ts from "eslint-config-next/typescript";
import { defineConfig } from "eslint/config";
export default defineConfig([
  ...next,
  ...ts,
  { ignores: ["src/shared/api/generated/**", ".next/**"] },
  {
    files: ["src/**/ui/**/*.{ts,tsx}", "src/widgets/**/*.tsx"],
    rules: {
      "no-restricted-globals": [
        "error",
        { name: "fetch", message: "Use the API client in shared/api." },
      ],
    },
  },
]);
