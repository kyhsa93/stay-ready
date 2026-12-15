import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
test("accessibility", async ({ page }) => {
  await page.goto("/");
  await page.getByRole("heading").waitFor();
  expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
});
