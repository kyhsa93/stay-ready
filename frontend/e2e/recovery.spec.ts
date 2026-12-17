import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
import { recover, recoveryCases } from "../ui/recovery";
for (const [mode, label] of Object.entries(recoveryCases))
  test("승인 복구 " + mode, async ({ page }) => {
    await mockProperties(page);
    const calls: string[] = [];
    page.on("request", (r) => calls.push(new URL(r.url()).pathname));
    const writes: unknown[] = [];
    page.on("request", (req) => {
      if (req.method() === "PUT") writes.push([req.url(), req.postDataJSON()]);
    });
    await page.goto("/properties/ga/arrivals/fault/room-changes/fault");
    const methods = await recover(page, mode);
    await expect(page.getByText(label, { exact: true })).toBeVisible();
    if (/^(put|get)40[13]$/.test(mode)) {
      await expect(
        page.getByRole("link", { name: "지점 다시 선택" }),
      ).toHaveAttribute("href", "/");
      await expect(page.getByRole("radio")).toHaveCount(0);
      await expect(page.getByRole("button")).toHaveCount(0);
      await expect(page.getByText(/1203호|1205호|예약 fault/)).toHaveCount(0);
      await page.evaluate(() => window.dispatchEvent(new Event("online")));
      expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
      expect(methods).toEqual(
        mode.startsWith("put") ? ["PUT"] : ["PUT", "GET"],
      );
      const api = calls.filter((p) => p.startsWith("/api/"));
      expect(api.slice(api.findIndex((p) => p.endsWith("/approval")))).toEqual(
        methods.map(
          () => "/api/v1/properties/ga/room-changes/fault/proposals/P/approval",
        ),
      );
      return;
    }
    expect(methods).toEqual(
      ["conflict", "superseded", "unavailable"].includes(mode)
        ? ["PUT"]
        : ["PUT", "GET"],
    );
    expect(writes).toHaveLength(1);
    if (mode !== "mismatch") {
      expect(calls.filter((p) => p.endsWith("/arrivals/fault"))).toHaveLength(
        2,
      );
      expect(
        calls.filter((p) => p === "/api/v1/properties/ga/room-changes/fault"),
      ).toHaveLength(2);
    }
    if (["conflict", "superseded"].includes(mode)) {
      await expect(
        page.getByRole("radio", { name: "추천 객실 1206호" }),
      ).not.toBeChecked();
      await expect(page.getByRole("radio")).toHaveCount(1);
      expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
    } else if (["missing", "unavailable"].includes(mode)) {
      await page.getByRole("radio").check();
      await page.getByRole("button", { name: "재승인 검토" }).click();
      expect(writes).toHaveLength(1);
      await page.getByRole("button", { name: "승인", exact: true }).click();
      await expect(page.getByText(label, { exact: true })).toBeVisible();
      expect(writes).toEqual([writes[0], writes[0]]);
    } else await expect(page.getByRole("radio")).toHaveCount(0);
  });
