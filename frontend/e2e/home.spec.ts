import { test, expect } from "@playwright/test";
test("지점 전환 시 예약이 섞이지 않는다", async ({ page }) => {
  await page.goto("/");
  const first = page.getByRole("button", { name: /지점 가/ });
  await first.focus();
  await page.keyboard.press("Enter");
  await expect(first).toHaveAttribute("aria-pressed", "true");
  await expect(page.getByRole("listitem")).toHaveCount(2);
  await expect(page.getByText("1203호")).toContainText("1203호");
  await expect(page.getByText("준비 완료")).toBeVisible();
  await page.getByRole("button", { name: /지점 나/ }).click();
  await expect(page.getByRole("listitem")).toHaveCount(1);
  await expect(page.getByText("1203호")).toHaveCount(0);
});
