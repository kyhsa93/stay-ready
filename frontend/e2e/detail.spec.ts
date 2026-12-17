import { test, expect } from "@playwright/test";
import { mockProperties } from "../ui/properties";
const path = "/properties/ga/arrivals/";
test("상세에서 서버 판정과 조건별 근거 시각을 확인한다", async ({ page }) => {
  await mockProperties(page);
  await page.goto(path + "A");
  await expect(page.getByText("준비 완료")).toBeVisible();
  await expect(page.getByRole("listitem")).toHaveCount(5);
  await expect(page.getByText("권장 조치")).toHaveCount(0);
  await expect(page.getByText(/16:00/)).toBeVisible();
  await expect(page.getByText(/15:30/)).toBeVisible();
  await page.goto(path + "C");
  await expect(
    page.getByRole("listitem").filter({ hasText: "실패" }),
  ).toContainText("1207호 검수 미완료");
  await page.goto(path + "unknown");
  const access = page.getByRole("listitem").filter({ hasText: "출입" });
  await expect(access).toContainText("미확인");
  await expect(access).toContainText("15:26");
  await expect(page.getByText("이전 권한 회수 확인")).toBeVisible();
});
test("대상 없음과 취소를 구분하고 필터를 보존한다", async ({ page }) => {
  await mockProperties(page);
  const filter = "?priority=urgent&readiness=not-ready";
  await page.goto(path + "missing" + filter);
  await expect(page.getByText("대상 없음")).toBeVisible();
  await expect(page.getByText("예약 취소")).toHaveCount(0);
  await page.getByRole("link", { name: "← 입실 목록" }).click();
  await expect(page.getByLabel("우선순위")).toHaveValue("urgent");
  await expect(page.getByLabel("준비 여부")).toHaveValue("not-ready");
  await page.route("**/api/v1/properties/ga/arrivals/C", (route) =>
    route.fulfill({
      status: 404,
      json: { code: "reservation-cancelled", message: "cancelled" },
    }),
  );
  await page.goto(path + "C" + filter);
  await expect(page.getByText("예약 취소")).toBeVisible();
  await expect(page.getByRole("link", { name: "← 입실 목록" })).toHaveAttribute(
    "href",
    path.slice(0, -1) + filter,
  );
});
test("일시 오류 후 같은 예약만 다시 조회한다", async ({ page }) => {
  await mockProperties(page);
  await page.route(
    "**/api/v1/properties/ga/arrivals/A",
    (route) =>
      route.fulfill({
        status: 503,
        json: { code: "failed", message: "retry" },
      }),
    { times: 1 },
  );
  await page.goto(path + "A");
  await page.getByRole("button", { name: "다시 조회" }).click();
  await expect(page.getByText("준비 완료")).toBeVisible();
  await expect(page.getByRole("main").getByRole("alert")).toHaveCount(0);
});
