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
const detailApi = "**/api/v1/properties/ga/arrivals/C";
const cancelled = {
  status: 404,
  json: { code: "reservation-cancelled", message: "cancelled" },
};
test("접수 직후 U04 취소가 먼저 와도 U08 제외까지 추적한다", async ({
  page,
}) => {
  await mockProperties(page);
  await page.goto(path);
  const submit = page.getByRole("button", { name: "입실 준비 재검사" });
  await expect(submit).toBeVisible();
  await page.route(detailApi, (route) => route.fulfill(cancelled));
  const seen = page.waitForResponse(
    (res) => res.status() === 404 && res.url().endsWith("/arrivals/C"),
  );
  let reads = 0;
  await page.route(post, (route) =>
    route.fulfill({
      status: 201,
      headers: { Location: location + "c1" },
      json: pending,
    }),
  );
  await page.route("**" + location + "c1", (route) =>
    route.fulfill({ json: ++reads === 1 ? pending : outcome("excluded") }),
  );
  await submit.click();
  await seen;
  await expect(page.getByText(recheckScreens.pending)).toBeVisible();
  await expect(page.getByText(recheckScreens.excluded)).toBeVisible();
  expect(reads).toBe(2);
  await expect(submit).toHaveCount(0);
});
for (const status of [404, 401, 403]) {
  test("접수 응답 유실 중 U04 " + status, async ({ page }) => {
    await page.clock.install();
    await mockProperties(page);
    await page.goto(path);
    const submit = page.getByRole("button", { name: "입실 준비 재검사" });
    await expect(submit).toBeVisible();
    const keys: string[] = [];
    await page.route(post, (route) => {
      keys.push(route.request().headers()["idempotency-key"]);
      return keys.length === 1
        ? route.abort()
        : route.fulfill({
            status: 200,
            headers: { Location: location + "c1" },
            json: outcome("excluded"),
          });
    });
    await submit.click();
    const recover = page.getByRole("button", { name: "같은 요청 복구" });
    await expect(recover).toBeVisible();
    await page.route(detailApi, (route) =>
      route.fulfill({ ...cancelled, status }),
    );
    const seen = page.waitForResponse(
      (res) => res.status() === status && res.url().endsWith("/arrivals/C"),
    );
    await page.clock.fastForward(5100);
    await seen;
    if (status !== 404) {
      await expect(
        page.getByText(status === 401 ? "인증 복구 필요" : "접근 불가", {
          exact: true,
        }),
      ).toBeVisible();
      await expect(recover).toHaveCount(0);
      expect(keys).toHaveLength(1);
      return;
    }
    await recover.click();
    await expect(page.getByText(recheckScreens.excluded)).toBeVisible();
    expect(keys).toEqual([keys[0], keys[0]]);
  });
}
