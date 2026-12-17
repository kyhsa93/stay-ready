import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
import { startCheck, recheckScreens } from "../ui/recheck";
test("재검사 진행과 접수 복구 접근성", async ({ page }) => {
  await mockProperties(page);
  for (const status of ["pending", "unknown"] as const) {
    await page.goto("/properties/ga/arrivals/C");
    await startCheck(page, status);
    await expect(page.getByText(recheckScreens[status])).toBeVisible();
    expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  }
});
