import { test, expect, type Page, type Locator } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { sizes } from "../ui/scenarios";
import { mockProperties } from "../ui/properties";
import { mockRecovery, recoveryCases } from "../ui/recovery";
import { inspectLayout } from "../ui/layout";

async function reach(page: Page, target: Locator) {
  await expect(target).toBeVisible();
  for (let i = 0; i < 20; i++) {
    if (await target.evaluate((el) => el === document.activeElement)) return;
    await page.keyboard.press("Tab");
  }
  await expect(target).toBeFocused();
}
async function inspect(page: Page) {
  await page.evaluate(() => document.fonts.ready.then(() => true));
  expect(await inspectLayout(page)).toEqual([]);
  expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
}
for (const [width, height] of sizes) {
  test.describe(width + "x" + height, () => {
    test.use({ viewport: { width, height } });
    test.beforeEach(async ({ page }) => {
      await mockProperties(page);
    });
    test("SC-01 목록과 상세 키보드 이동", async ({ page }) => {
      await page.goto("/properties/ga/arrivals");
      await reach(page, page.getByRole("link", { name: "예약 A 상세" }));
      await inspect(page);
      await page.keyboard.press("Enter");
      await expect(
        page
          .getByRole("region", { name: "입실 정보" })
          .getByText("준비 완료", { exact: true }),
      ).toBeVisible();
      await reach(page, page.getByRole("link", { name: "← 입실 목록" }));
      await inspect(page);
      await page.keyboard.press("Enter");
      await expect(
        page.getByRole("link", { name: "예약 A 상세" }),
      ).toBeVisible();
    });
    for (const conflict of [false, true])
      test(
        conflict ? "SC-03 승인 충돌 복구" : "SC-02 승인 확인",
        async ({ page }) => {
          const seen: string[] = [];
          const statuses: number[] = [];
          page.on("response", (r) => {
            if (r.url().endsWith("/approval")) statuses.push(r.status());
          });
          if (conflict) await mockRecovery(page, "conflict");
          else
            await page.route("**/approval", (route) =>
              route.fulfill({
                status: 201,
                json: {
                  changeId: "fault",
                  proposalId: "P",
                  roomId: "r5",
                  expectedReservationVersion: 1,
                  approvedAt: "2026-12-16T15:32:00+09:00",
                  changeHref: "/api/v1/properties/ga/room-changes/fault",
                },
              }),
            );
          page.on("request", (r) => {
            if (r.method() === "PUT") seen.push(r.url());
          });
          await page.goto("/properties/ga/arrivals/fault/room-changes/fault");
          await reach(page, page.getByRole("radio"));
          await page.keyboard.press("Space");
          const trigger = page.getByRole("button", { name: "승인 검토" });
          await reach(page, trigger);
          await page.keyboard.press("Enter");
          const dialog = page.getByRole("dialog");
          const cancel = dialog.getByRole("button", { name: "취소" });
          const approve = dialog.getByRole("button", {
            name: "승인",
            exact: true,
          });
          await expect(cancel).toBeFocused();
          await expect(dialog).toContainText("새 1205호");
          await inspect(page);
          await page.keyboard.press("Tab");
          await expect(approve).toBeFocused();
          await page.keyboard.press("Tab");
          await expect(cancel).toBeFocused();
          await page.keyboard.press("Escape");
          await expect(trigger).toBeFocused();
          expect(seen).toEqual([]);
          await page.keyboard.press("Enter");
          await expect(cancel).toBeFocused();
          await page.keyboard.press("Tab");
          await expect(approve).toBeFocused();
          await page.keyboard.press("Enter");
          await expect(
            page.getByText(
              conflict ? recoveryCases.conflict : "1205호 승인 기록",
              { exact: true },
            ),
          ).toBeVisible();
          await inspect(page);
          if (conflict) {
            const next = page.getByRole("radio", { name: "추천 객실 1206호" });
            await expect(next).not.toBeChecked();
            await reach(page, next);
            await page.keyboard.press("Space");
            await expect(next).toBeChecked();
          }
          expect(statuses).toEqual([conflict ? 409 : 201]);
          expect(seen).toHaveLength(1);
        },
      );
  });
}
