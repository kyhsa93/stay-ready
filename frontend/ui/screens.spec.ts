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
      if (scenario.name === "summary-error")
        await page.route("**/readiness-summary", (route) =>
          route.fulfill({
            status: 503,
            json: { code: "failure", message: "retry" },
          }),
        );
      const response = await page.goto(scenario.path);
      expect(response?.ok()).toBe(true);
      await expect(page.getByRole("main")).toBeVisible();
      await expect(
        page.getByText(scenario.ready, { exact: true }),
      ).toBeVisible();
      if (scenario.name === "arrivals")
        await expect(
          page.getByRole("link", { name: "긴급 1건" }),
        ).toBeVisible();
      if (scenario.name === "summary-error")
        await expect(page.getByText("예약 A")).toBeVisible();
      await page.evaluate(() => document.fonts.ready.then(() => true));
      await info.attach(id, {
        body: await page.screenshot({ fullPage: true, animations: "disabled" }),
        contentType: "image/png",
      });
      expect.soft(await inspectLayout(page)).toEqual([]);
      await expect
        .soft(page.locator("body"))
        .toMatchAriaSnapshot({ name: id + ".aria.yml" });
      await expect(page).toHaveScreenshot(id + ".png", {
        fullPage: true,
        animations: "disabled",
        caret: "hide",
      });
    });
  }
}
