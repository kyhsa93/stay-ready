import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
test("지점 선택 전후 접근성", async ({ page }) => {
  await mockProperties(page);
  await page.goto("/");
  await expect(page.getByRole("link", { name: /지점 나/ })).toBeVisible();
  expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  for (const branch of ["가", "나"]) {
    await page
      .getByRole("link", { name: new RegExp("지점 " + branch) })
      .click();
    await expect(page.getByRole("link", { name: "긴급 1건" })).toBeVisible();
    await expect(page.getByText("1203호")).toBeVisible();
    await expect(page).toHaveTitle("입실 예정 | StayReady");
    expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
    await page.getByRole("link", { name: /지점 선택/ }).click();
  }
});
