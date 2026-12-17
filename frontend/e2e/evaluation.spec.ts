import { expect, test } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { sample } from "../ui/evaluation";
const url = "/evaluation-runs/run1";
const path = "**/api/v1" + url;
test("TC-19 두 운영 방식과 문제 사례", async ({ page }) => {
  await page.route(path, (r) => r.fulfill({ json: sample() }));
  await page.goto(url);
  for (const method of ["전수 확인", "예외 중심 확인"]) {
    const table = page.getByRole("table", { name: method });
    for (const cell of [
      "8/10",
      method === "전수 확인" ? "0/100" : "80/100",
      "2/4",
      "1/4",
      "1/6",
    ])
      await expect(table.getByText(cell, { exact: true })).toBeVisible();
  }
  await expect(page.getByText("오안내 · 예약 A")).toBeVisible();
  await expect(page.getByText("미탐 · 예약 C")).toBeVisible();
  expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
});
test("TC-19 분모 0과 경계 표본", async ({ page }) => {
  const report = sample();
  report.sampleSize = 3;
  report.comparisons[0].metrics["on-time-readiness"] = {
    numerator: 2,
    denominator: 3,
    value: 2 / 3,
  };
  let zero = true;
  await page.route(path, (r) =>
    r.fulfill({ json: zero ? sample(true) : report }),
  );
  await page.goto(url);
  await expect(page.getByText("산출 불가")).toHaveCount(10);
  zero = false;
  await page.getByRole("button").click();
  await expect(page.getByText("2/3", { exact: true })).toBeVisible();
});
for (const status of [403, 404]) {
  test("TC-19 이전 결과 제거 " + status, async ({ page }) => {
    let denied = false;
    await page.route(path, (r) =>
      r.fulfill(denied ? { status, json: {} } : { json: sample() }),
    );
    await page.goto(url);
    await expect(page.getByRole("table")).toHaveCount(2);
    denied = true;
    await page.getByRole("button").click();
    await expect(page.locator("main [role=alert]")).toContainText(
      status === 403 ? "권한" : "찾을 수",
    );
    await expect(page.getByRole("table")).toHaveCount(0);
    await expect(page.getByText("미탐 · 예약 C")).toHaveCount(0);
  });
}
