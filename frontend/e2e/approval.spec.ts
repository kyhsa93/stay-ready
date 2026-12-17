import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
const path = "/properties/ga/arrivals/fault/room-changes/fault";
for (const status of [200, 201]) {
  test("승인 확인과 연속 클릭 " + status, async ({ page }) => {
    await mockProperties(page);
    const writes: unknown[] = [];
    const gate = Promise.withResolvers<void>();
    await page.route("**/approval", async (route) => {
      const req = route.request();
      writes.push([
        req.method(),
        new URL(req.url()).pathname,
        req.postDataJSON(),
      ]);
      await gate.promise;
      await route.fulfill({
        status,
        json: {
          changeId: "fault",
          proposalId: "P",
          roomId: "r5",
          expectedReservationVersion: 1,
          approvedAt: "2026-12-16T15:32:00+09:00",
          changeHref: "/api/v1/properties/ga/room-changes/fault",
        },
      });
    });
    await page.goto(path);
    await page.getByRole("radio").check();
    const trigger = page.getByRole("button", { name: "승인 검토" });
    await trigger.click();
    const dialog = page.getByRole("dialog");
    await expect(dialog).toContainText("이전 1203호");
    await expect(dialog).toContainText("새 1205호");
    const dismiss = page.getByRole("button", { name: "취소" });
    await expect(dismiss).toBeFocused();
    await dismiss.click();
    await trigger.click();
    await page.keyboard.press("Escape");
    await expect(trigger).toBeFocused();
    await trigger.click();
    expect(writes).toEqual([]);
    if (status === 201)
      expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
    await dialog.getByRole("button", { name: "승인", exact: true }).dblclick();
    await expect(dialog.getByText("승인 요청 중")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(dialog).toBeVisible();
    gate.resolve();
    await expect(page.getByText("1205호 승인 기록")).toBeVisible();
    await expect(page.getByText("배정 완료")).toHaveCount(0);
    expect(writes).toEqual([
      [
        "PUT",
        "/api/v1/properties/ga/room-changes/fault/proposals/P/approval",
        { expectedReservationVersion: 1 },
      ],
    ]);
  });
}
