import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
test("지점 선택 전후 접근성", async ({ page }) => {
  await page.goto("/");
  for (const branch of ["", "지점 가", "지점 나"]) {
    if (branch)
      await page.getByRole("button", { name: new RegExp(branch) }).click();
    expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  }
});
