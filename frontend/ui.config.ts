import { defineConfig } from "@playwright/test";
import base from "./playwright.config";
export default defineConfig({
  ...base,
  testDir: "ui",
  projects: [
    {
      name: "chromium",
      use: {
        browserName: "chromium",
        locale: "ko-KR",
        timezoneId: "Asia/Seoul",
        colorScheme: "light",
        deviceScaleFactor: 1,
        reducedMotion: "reduce",
      },
    },
  ],
  workers: 2,
  updateSnapshots: "none",
  snapshotPathTemplate: "{testDir}/baselines/{arg}{ext}",
  expect: { toHaveScreenshot: { threshold: 0.2, maxDiffPixels: 50 } },
});
