import { test, expect } from "@playwright/test";
import { mockProperties } from "../ui/properties";
const path = "/properties/ga/arrivals";
test("교집합 필터를 상세와 복귀·새로고침에서 유지한다", async ({ page }) => {
  await mockProperties(page);
  await page.goto(path);
  await page.getByLabel("우선순위").selectOption("urgent");
  await page.getByLabel("준비 여부").selectOption("ready");
  await expect(page.getByText("조건에 맞는 예약이 없습니다")).toBeVisible();
  await page.getByLabel("준비 여부").selectOption("not-ready");
  await page.getByRole("link", { name: "예약 C 상세" }).click();
  await expect(page).toHaveURL(
    /arrivals\/C\?priority=urgent&readiness=not-ready$/,
  );
  await page.goBack();
  await page.reload();
  await expect(page.getByLabel("우선순위")).toHaveValue("urgent");
  await expect(page.getByLabel("준비 여부")).toHaveValue("not-ready");
  await expect(page.getByRole("listitem")).toHaveCount(1);
});
test("200건에서 필터 변경 후 커서를 버린다", async ({ page }) => {
  await mockProperties(page);
  const calls: string[] = [];
  await page.route("**/api/v1/properties/ga/arrivals**", (route) => {
    const url = new URL(route.request().url());
    calls.push(url.search);
    const second = url.searchParams.has("cursor");
    return route.fulfill({
      json: {
        items: Array.from({ length: 100 }, (_, i) => ({
          reservationId: "A" + (i + (second ? 100 : 0)),
          roomId: "1205",
          priority: "urgent",
          readiness: "not-ready",
          reasonCodes: [],
          checkInAt: "2026-12-16T16:00:00+09:00",
        })),
        nextCursor: second ? null : "next",
      },
    });
  });
  await page.goto(path);
  await page.getByText("더 보기").click();
  await expect(page.getByRole("listitem")).toHaveCount(200);
  await expect(
    page.getByRole("link", { name: "예약 A199 상세" }),
  ).toHaveAttribute("href", path + "/A199");
  await page.getByLabel("우선순위").selectOption("urgent");
  await expect(page.getByRole("listitem")).toHaveCount(100);
  expect(calls).toEqual([
    "?limit=100",
    "?cursor=next&limit=100",
    "?limit=100&priority=urgent",
  ]);
});
