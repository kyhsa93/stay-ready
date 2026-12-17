import { test, expect } from "@playwright/test";
import { mockProperties } from "../ui/properties";
const first = "/api/v1/properties";
const second = first + "?cursor=next";
test("지점 전환 시 같은 객실 번호의 예약도 섞이지 않는다", async ({ page }) => {
  const calls = await mockProperties(page);
  await page.goto("/");
  await expect(page.getByRole("link", { name: /지점 나/ })).toBeVisible();
  expect(calls).toEqual([first, second]);
  await page.getByRole("link", { name: /지점 가/ }).focus();
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/\/properties\/ga\/arrivals$/);
  await expect(page.getByRole("listitem")).toHaveCount(2);
  await expect(page.getByText("1203호")).toBeVisible();
  await expect(page.getByText("준비 완료")).toBeVisible();
  await page.getByRole("link", { name: /지점 선택/ }).click();
  await page.getByRole("link", { name: /지점 나/ }).click();
  await expect(page).toHaveURL(/\/properties\/na\/arrivals$/);
  await expect(page.getByText("예약 B")).toBeVisible();
  await expect(page.getByRole("listitem")).toHaveCount(1);
  await expect(page.getByText("예약 A")).toHaveCount(0);
  await expect(page.getByText("준비 완료")).toHaveCount(0);
});
for (const id of ["na", "other"]) {
  test("직접 진입과 새로고침 시 권한 재검사 " + id, async ({ page }) => {
    const calls = await mockProperties(page);
    for (const mode of ["direct", "reload"]) {
      calls.length = 0;
      if (mode === "direct") await page.goto("/properties/" + id + "/arrivals");
      else await page.reload();
      if (id === "na") {
        await expect(page.getByText("예약 B")).toBeVisible();
        expect(calls).toEqual([first, second, first + "/na/arrivals"]);
      } else {
        await expect(page.getByText("접근 불가")).toBeVisible();
        expect(calls).toEqual([first, second]);
      }
    }
  });
}
test("허용 지점 없음과 403을 구분한다", async ({ page }) => {
  let denied = false;
  await page.route("**/api/v1/properties", (route) =>
    route.fulfill(
      denied
        ? { status: 403, json: { code: "forbidden", message: "denied" } }
        : { json: { items: [], nextCursor: null } },
    ),
  );
  await page.goto("/");
  await expect(page.getByText("허용 지점 없음")).toBeVisible();
  denied = true;
  await page.getByRole("button", { name: "다시 조회" }).click();
  await expect(page.getByText("접근 불가")).toBeVisible();
  await expect(page.getByText("허용 지점 없음")).toHaveCount(0);
});
