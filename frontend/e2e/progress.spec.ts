import { test, expect } from "@playwright/test";
import { mockProperties } from "../ui/properties";
import { scenarios } from "../ui/scenarios";
import { progressChange } from "../ui/progress";
for (const screen of scenarios.filter((s) => s.name.startsWith("progress-"))) {
  test(screen.name, async ({ page }) => {
    const calls = await mockProperties(page);
    await page.goto(screen.path);
    await expect(page.getByText(screen.ready, { exact: true })).toBeVisible();
    if (screen.name === "progress-revoke") {
      await expect(page.getByText("새 권한 보류")).toBeVisible();
      await expect(
        page.getByRole("button", { name: "회수 재조회" }),
      ).toBeVisible();
    }
    if (
      [
        "progress-revoke",
        "progress-unknown",
        "progress-retry",
        "progress-failure",
      ].includes(screen.name)
    )
      await expect(page.getByText("안내 보류")).toBeVisible();
    expect(
      calls.filter((c) => c.endsWith("/arrivals/" + screen.name)),
    ).toHaveLength(
      ["progress-ready", "progress-withdrawn"].includes(screen.name) ? 2 : 1,
    );
  });
}
test("발송 이후 재검증이 끝나면 U04를 갱신하고 폴링 종료", async ({ page }) => {
  await mockProperties(page);
  let count = 0;
  await page.route(
    "**/api/v1/properties/ga/room-changes/progress-withdrawn",
    (route) =>
      route.fulfill({
        json: {
          ...progressChange("progress-withdrawn"),
          stage: ++count === 1 ? "rechecking" : "completed",
        },
      }),
  );
  await page.goto(
    "/properties/ga/arrivals/progress-withdrawn/room-changes/progress-withdrawn",
  );
  await expect(page.getByText("재검증 중")).toBeVisible();
  await expect(page.getByText("준비 완료")).toHaveCount(0);
  await expect(page.getByText("1205호 검수 미완료")).toBeVisible();
  await page.waitForTimeout(2200);
  expect(count).toBe(2);
});
for (const op of ["U06", "U04"])
  for (const status of [401, 403]) {
    test(op + " 권한 차단 " + status, async ({ page }) => {
      await mockProperties(page);
      let n = 0;
      await page.route(
        "**/api/v1/properties/ga/" +
          (op === "U06" ? "room-changes" : "arrivals") +
          "/progress-ready",
        (route) => {
          n++;
          if (op === "U04" && n === 1) return route.fallback();
          return route.fulfill({
            status,
            json: { code: "denied", message: "denied" },
          });
        },
      );
      await page.goto(
        "/properties/ga/arrivals/progress-ready/room-changes/progress-ready",
      );
      await expect(
        page.getByRole("heading", {
          name: status === 401 ? "인증 복구 필요" : "접근 불가",
        }),
      ).toBeVisible();
      await expect(page.getByRole("button")).toHaveCount(0);
      await expect(
        page.getByText(/지점 가|progress-ready|1203호|1205호|변경 처리 완료/),
      ).toHaveCount(0);
      await expect(
        page.getByRole("link", { name: "지점 다시 선택" }),
      ).toBeVisible();
      expect(n).toBe(op === "U04" ? 2 : 1);
    });
  }
test("지점 시간대의 작업 및 최종 검사 시각", async ({ page }) => {
  await mockProperties(page);
  await page.route("**/api/v1/properties", (route) =>
    route.fulfill({
      json: {
        items: [{ name: "가", id: "ga", timeZone: "UTC" }],
        nextCursor: null,
      },
    }),
  );
  await page.goto(
    "/properties/ga/arrivals/progress-ready/room-changes/progress-ready",
  );
  await expect(page.getByText("마지막 확인 06:33").first()).toBeVisible();
  await expect(page.getByText("마지막 검사 06:34")).toBeVisible();
});
