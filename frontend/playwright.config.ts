import { defineConfig } from "@playwright/test";
const baseURL = "http://127.0.0.1:3100";
export default defineConfig({
  testDir: "e2e",
  forbidOnly: true,
  retries: 0,
  use: { baseURL, trace: "retain-on-failure" },
  reporter: [["list"], ["html", { open: "never" }]],
  webServer: {
    command: "npm run start -- --hostname 127.0.0.1 --port 3100",
    url: baseURL,
    timeout: 120000,
  },
  projects: [
    { name: "e2e", testIgnore: /\.a11y\.spec\.ts$/ },
    { name: "accessibility", testMatch: /\.a11y\.spec\.ts$/ },
  ],
});
