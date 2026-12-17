import { expect, test } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
import { checkHistoryDetail, historyCases, mockHistory } from "../ui/history";
const path = "/api/v1/properties/ga/reservations/A/history";
for (const [mode, ready] of Object.entries(historyCases)) {
  test("예약 처리 이력 " + mode, async ({ page }) => {
    await mockProperties(page);
    const calls: string[] = [];
    page.on("request", (req) => calls.push(new URL(req.url()).pathname));
    const reads = await mockHistory(page, mode);
    await page.goto("/properties/ga/arrivals/A");
    const panel = page.getByRole("region", { name: "처리 이력" });
    await expect(panel).toBeVisible();
    await checkHistoryDetail(page, mode);
    expect(reads).toEqual([]);
    await panel.getByText("이력 보기").click();
    const rows = panel.getByRole("listitem");
    if (mode === "older") {
      await panel.getByText("이전 기록 더 보기").click();
      await expect(rows).toHaveCount(8);
      expect(reads).toEqual([path, path + "?cursor=next"]);
      await expect(rows).toHaveText([
        /15:37.*재검증.*준비 완료/,
        /안내.*성공/,
        /발급.*성공/,
        /회수.*성공/,
        /배정.*성공/,
        /승인/,
        /추천/,
        /15:30.*시설 고장/,
      ]);
    }
    await expect(panel.getByText(ready, { exact: true })).toBeVisible();
    if (mode === "blocked")
      await expect(rows).toHaveText([
        /안내.*보류/,
        /발급.*보류/,
        /회수.*미확인/,
        /배정.*실패/,
      ]);
    if (mode === "cancelled") {
      await expect(page.getByText("예약 취소")).toBeVisible();
      await expect(rows).toHaveText([
        /예약.*취소/,
        /승인/,
        /추천/,
        /시설 고장/,
      ]);
      await expect(page.getByText("준비 완료")).toHaveCount(0);
    }
    if (mode === "error") {
      await expect(page.getByText("준비 조건")).toBeVisible();
      await panel.getByText(ready).click();
      await expect(rows).toHaveCount(5);
      expect(reads).toEqual([path, path]);
      expect(
        calls.filter((x) => x === "/api/v1/properties/ga/arrivals/A"),
      ).toHaveLength(1);
    }
    if (["older", "blocked", "cancelled"].includes(mode))
      expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
    await panel.getByText("이력 닫기").click();
    await expect(rows).toHaveCount(0);
  });
}
test("현재 입실 대상에서 제외된 예약도 U05로 취소 전 기록을 확인한다", async ({
  page,
}) => {
  await mockProperties(page);
  await mockHistory(page, "cancelled");
  await page.route("**/api/v1/properties/ga/arrivals/A", (route) =>
    route.fulfill({
      status: 404,
      json: { code: "resource-not-found", message: "대상 없음" },
    }),
  );
  await page.goto("/properties/ga/arrivals/A");
  await expect(page.getByText("대상 없음")).toBeVisible();
  await page.getByText("이력 보기").click();
  await expect(page.getByRole("listitem")).toHaveText([
    /예약.*취소/,
    /승인/,
    /추천/,
    /시설 고장/,
  ]);
  await expect(page.getByText("준비 조건")).toHaveCount(0);
});
