import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
import { notifications, sample } from "../ui/notifications";
test("지점별 알림 읽음과 후속 수신", async ({ page }) => {
  await mockProperties(page);
  await notifications(page, "new");
  const path = "/properties/ga/arrivals";
  await page.goto(path);
  const bell = page.getByRole("button", { name: /알림 센터/ });
  await expect(bell).toHaveAccessibleName(/2건/);
  await bell.focus();
  await page.keyboard.press("Enter");
  const dialog = page.getByRole("dialog", { name: "알림 센터" });
  await expect(dialog).toContainText("1203호 · 청소 필요");
  expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  await dialog.getByText("읽음 처리").first().click();
  await expect(dialog.getByText("읽음", { exact: true })).toHaveCount(1);
  await dialog.getByText("모두 읽음").click();
  await page.keyboard.press("Escape");
  await expect(bell).toBeFocused();
  await page.reload();
  await bell.click();
  await expect(dialog.getByText("읽음", { exact: true })).toHaveCount(2);
  await dialog.getByText("닫기").click();
  await page.goto("/properties/na/arrivals");
  await expect(bell).toHaveAccessibleName(/2건/);
  await page.goto(path);
  await expect(bell).toHaveAccessibleName("알림 센터");
  await page.route("**/notifications", (route) =>
    route.fulfill({ json: { items: [{ ...sample, eventId: "e2" }, sample] } }),
  );
  await expect(bell).toHaveAccessibleName(/1건/, { timeout: 10000 });
});
test("알림 오류 후 빈 상태 복구", async ({ page }) => {
  await mockProperties(page);
  await notifications(page, "error");
  await page.goto("/properties/ga/arrivals");
  await page.getByRole("button", { name: /알림 센터/ }).click();
  await notifications(page, "empty");
  await page.getByText("알림 다시 조회").click();
  await expect(page.getByText("수신한 알림이 없습니다.")).toBeVisible();
});
