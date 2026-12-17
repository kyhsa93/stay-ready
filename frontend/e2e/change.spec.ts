import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
const base = "/properties/ga/arrivals/";
test("후보 명시 선택, 상세 필터 복귀와 재조회", async ({ page }) => {
  await mockProperties(page);
  const writes: string[] = [];
  page.on("request", (req) => {
    if (req.url().includes("/api/") && req.method() !== "GET")
      writes.push(req.url());
  });
  await page.goto(base + "fault?priority=urgent");
  await page.getByRole("link", { name: /객실 변경 확인/ }).click();
  await expect(page.getByText("현재 객실 1203호")).toBeVisible();
  const radio = page.getByRole("radio", { name: "추천 객실 1205호" });
  await expect(radio).not.toBeChecked();
  await radio.focus();
  await page.keyboard.press("Space");
  await expect(page.getByText("승인 대상 · 1205호")).toBeVisible();
  await expect(page).toHaveTitle("객실 변경 | StayReady");
  expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  await page.getByRole("button", { name: "다시 조회" }).click();
  await expect(radio).not.toBeChecked();
  await page.getByRole("link", { name: /예약 상세/ }).click();
  await expect(page).toHaveURL(/fault\?priority=urgent$/);
  expect(writes).toEqual([]);
});
test("후보 없음은 재조회만 가능하다", async ({ page }) => {
  const calls = await mockProperties(page);
  await page.goto(base + "empty/room-changes/empty");
  await expect(page.getByText("대체 가능 객실 없음")).toBeVisible();
  await expect(page.getByRole("radio")).toHaveCount(0);
  await expect(page.getByRole("button")).toHaveCount(1);
  await page.getByRole("button").click();
  await expect
    .poll(() => calls.filter((x) => x.endsWith("/room-changes/empty")).length)
    .toBe(2);
});
