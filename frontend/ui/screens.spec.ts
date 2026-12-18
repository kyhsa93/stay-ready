import { notifications } from "./notifications";
import { mockArrivalSample } from "./arrivalSamples";
import { startCheck } from "./recheck";
import { sample } from "./evaluation";
import { checkHistoryDetail, mockHistory } from "./history";
import { recover } from "./recovery";
import { mockProperties } from "./properties";
import { test, expect } from "@playwright/test";
import { inspectLayout } from "./layout";
import { scenarios, sizes } from "./scenarios";
for (const scenario of scenarios) {
  for (const [width, height] of sizes) {
    const id = scenario.name + "-" + width + "x" + height;
    test(id, async ({ page }, info) => {
      await page.setViewportSize({ width, height });
      await mockProperties(page);
      if (scenario.name.startsWith("evaluation-"))
        await page.route("**/api/v1/evaluation-runs/run1", (route) =>
          route.fulfill(
            scenario.name === "evaluation-denied"
              ? { status: 403, json: {} }
              : { json: sample(scenario.name === "evaluation-zero") },
          ),
        );
      const responses = new Map<string, { status: number; json: object }>([
        [
          "empty-properties",
          { status: 200, json: { items: [], nextCursor: null } },
        ],
        [
          "forbidden",
          { status: 403, json: { code: "forbidden", message: "denied" } },
        ],
        [
          "properties-error",
          { status: 500, json: { code: "failure", message: "retry" } },
        ],
      ]);
      const mock = responses.get(scenario.name);
      if (mock)
        await page.route("**/api/v1/properties", (route) =>
          route.fulfill(mock),
        );
      if (scenario.name === "arrivals-error")
        await page.route("**/api/v1/properties/ga/arrivals**", (route) =>
          route.fulfill({
            status: 503,
            json: { code: "failed", message: "retry" },
          }),
        );
      if (scenario.name === "summary-error")
        await page.route("**/readiness-summary", (route) =>
          route.fulfill({
            status: 503,
            json: { code: "failure", message: "retry" },
          }),
        );
      if (scenario.name === "detail-error")
        await page.route(
          "**/api/v1/properties/ga/arrivals/A",
          (route) =>
            route.fulfill({
              status: 503,
              json: { code: "failed", message: "retry" },
            }),
          { times: 1 },
        );
      const interrupted = ["approval-stale", "approval-interrupted"].includes(
        scenario.name,
      );
      if (interrupted) await page.clock.install();
      if (scenario.name.startsWith("history-"))
        await mockHistory(page, scenario.name.slice(8), {
          persistentError: true,
        });
      if (scenario.name.startsWith("notifications-"))
        await notifications(page, scenario.name.slice(14));
      await mockArrivalSample(page, scenario.name);
      const response = await page.goto(scenario.path);
      if (scenario.name.startsWith("notifications-")) {
        await expect(
          page
            .getByRole("region", { name: "오늘의 입실 예약" })
            .getByText("예약 A", { exact: true }),
        ).toBeVisible();
        await page.getByRole("button", { name: /알림 센터/ }).click();
      }
      const fullPage = scenario.name !== "arrivals-many";
      if (!fullPage) {
        await page.getByRole("button", { name: "더 보기" }).click();
        const rows = page.getByRole("listitem");
        await expect(rows).toHaveCount(200);
        await page.evaluate(() => document.fonts.ready.then(() => true));
        await rows
          .last()
          .evaluate((el) =>
            el.scrollIntoView({ block: "end", behavior: "instant" }),
          );
      }
      if (scenario.name.startsWith("history-")) {
        await checkHistoryDetail(page, scenario.name.slice(8));
        await page.getByRole("button", { name: "이력 보기" }).click();
        if (scenario.name === "history-older")
          await page.getByText("이전 기록 더 보기").click();
      }
      if (scenario.name.startsWith("recheck-"))
        await startCheck(page, scenario.name.slice(8));
      if (scenario.name.startsWith("recovery-"))
        await recover(page, scenario.name.slice(9));
      if (scenario.name.startsWith("approval-")) {
        await page.route("**/proposals/P/approval", async (route) => {
          if (scenario.name === "approval-pending") return;
          if (scenario.name === "approval-unknown") return route.abort();
          return route.fulfill({
            status: 201,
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
        await page.getByRole("radio").check();
        await page.getByRole("button", { name: "승인 검토" }).click();
        if (interrupted) {
          if (scenario.name === "approval-interrupted")
            await page.keyboard.press("Escape");
          await page.route("**/api/v1/properties/ga/arrivals/fault", (route) =>
            route.fulfill({
              status: 503,
              json: { code: "unavailable", message: "retry" },
            }),
          );
          await page.clock.fastForward(5100);
        } else if (scenario.name !== "approval-dialog")
          await page.getByRole("button", { name: "승인", exact: true }).click();
      }
      if (scenario.name === "change-selected")
        await page.getByRole("radio").check();
      if (scenario.name === "arrival-detail")
        await expect(
          page.getByRole("link", { name: "← 입실 목록" }),
        ).toHaveAttribute(
          "href",
          "/properties/ga/arrivals?priority=urgent&readiness=not-ready",
        );
      expect(response?.ok()).toBe(true);
      await expect(page.locator("main")).toBeVisible();
      if (scenario.name.startsWith("arrivals"))
        await expect(
          page.getByRole("link", { name: "긴급 1건" }),
        ).toBeVisible();
      await expect(
        page.getByText(scenario.ready, { exact: true }),
      ).toBeVisible();
      if (scenario.name === "summary-error")
        await expect(page.getByText("예약 A")).toBeVisible();
      await page.evaluate(() => document.fonts.ready.then(() => true));
      if (scenario.name === "arrivals-long") {
        const row = page.getByRole("listitem").first();
        for (const label of ["1200호", "미준비"]) {
          const lines = await row
            .getByText(label, { exact: true })
            .evaluate((el) => {
              const range = document.createRange();
              range.selectNodeContents(el);
              return range.getClientRects().length;
            });
          expect.soft(lines, label).toBe(1);
        }
      }
      await info.attach(id, {
        body: await page.screenshot({ fullPage, animations: "disabled" }),
        contentType: "image/png",
      });
      expect.soft(await inspectLayout(page)).toEqual([]);
      await expect
        .soft(page.locator("body"))
        .toMatchAriaSnapshot({ name: id + ".aria.yml" });
      await expect(page).toHaveScreenshot(id + ".png", {
        fullPage,
        animations: "disabled",
        caret: "hide",
      });
    });
  }
}
