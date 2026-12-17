import { test, expect } from "@playwright/test";
import { mockProperties } from "../ui/properties";
import {
  startCheck,
  recheckScreens,
  post,
  pending,
  location,
  outcome,
} from "../ui/recheck";
const path = "/properties/ga/arrivals/C?priority=urgent&readiness=not-ready";
for (const [key, text] of Object.entries(recheckScreens)) {
  test("재검사 " + key, async ({ page }) => {
    const calls = await mockProperties(page);
    await page.goto(path);
    await startCheck(page, key);
    await expect(page.getByText(text, { exact: true })).toBeVisible();
    if (key === "completed" || key === "excluded") {
      await expect
        .poll(() => calls.filter((p) => p.endsWith("/arrivals/C")).length)
        .toBe(3);
    }
    if (key === "excluded") {
      await expect(page.getByRole("button")).toHaveCount(0);
      await page.getByRole("link", { name: "← 입실 목록" }).click();
      await expect(page.getByLabel("우선순위")).toHaveValue("urgent");
      await expect(page.getByLabel("준비 여부")).toHaveValue("not-ready");
    }
  });
}
for (const fallback of [false, true])
  test(
    (fallback ? "randomUUID 미지원 환경" : "기본 환경") +
      " 본문 없이 한 번 제출, 유실 복구와 새 키 구별",
    async ({ page }) => {
      if (fallback)
        await page.addInitScript(() => {
          Object.defineProperty(crypto, "randomUUID", { value: undefined });
        });
      await mockProperties(page);
      const keys: string[] = [];
      await page.route(post, async (route) => {
        const req = route.request();
        expect(req.postData()).toBeNull();
        keys.push(req.headers()["idempotency-key"]);
        if (keys.length === 1) return route.abort();
        const id = keys.length === 2 ? "c1" : "c2";
        return route.fulfill({
          status: keys.length === 2 ? 200 : 201,
          headers: { Location: location + id },
          json: { ...pending, id },
        });
      });
      await page.route("**" + location + "*", (route) =>
        route.fulfill({
          json: {
            ...outcome("completed"),
            id: route.request().url().split("/").at(-1),
          },
        }),
      );
      await page.goto(path);
      await page
        .getByRole("button", { name: "입실 준비 재검사" })
        .evaluate((el) => {
          (el as HTMLButtonElement).click();
          (el as HTMLButtonElement).click();
        });
      await page.getByRole("button", { name: "같은 요청 복구" }).click();
      await expect(page.getByText("재검사 완료")).toBeVisible();
      await page.getByRole("button", { name: "입실 준비 재검사" }).click();
      await expect(page.getByText("재검사 완료")).toBeVisible();
      expect(keys).toHaveLength(3);
      for (const key of keys)
        expect(key).toMatch(
          /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/,
        );
      expect(keys[1]).toBe(keys[0]);
      expect(keys[2]).not.toBe(keys[0]);
    },
  );
