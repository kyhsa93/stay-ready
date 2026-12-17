import { test, expect } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { mockProperties } from "../ui/properties";
test("지점 선택 전후 접근성", async ({ page }) => {
  await mockProperties(page);
  await page.goto("/");
  await expect(page.getByRole("link", { name: /지점 나/ })).toBeVisible();
  expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  for (const branch of ["가", "나"]) {
    await page
      .getByRole("link", { name: new RegExp("지점 " + branch) })
      .click();
    await expect(page.getByRole("link", { name: "긴급 1건" })).toBeVisible();
    await expect(page.getByText("1203호")).toBeVisible();
    await expect(page).toHaveTitle("입실 예정 | StayReady");
    expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
    await page.getByRole("link", { name: /지점 선택/ }).click();
  }
});
test("예약 상세 판정과 미확인·대상 없음 접근성", async ({ page }) => {
  await mockProperties(page);
  for (const [id, text] of [
    ["A", "준비 완료"],
    ["C", "1207호 검수 미완료"],
    ["unknown", "원본 시스템 응답 없음"],
    ["missing", "대상 없음"],
  ]) {
    await page.goto("/properties/ga/arrivals/" + id);
    await expect(page.getByText(text, { exact: true })).toBeVisible();
    expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  }
});
test("회수 미확인과 재검증 결과 접근성", async ({ page }) => {
  await mockProperties(page);
  for (const [key, text] of [
    ["revoke", "회수 미확인"],
    ["withdrawn", "1205호 검수 미완료"],
  ]) {
    await page.goto(
      "/properties/ga/arrivals/progress-" +
        key +
        "/room-changes/progress-" +
        key,
    );
    await expect(page.getByText(text)).toBeVisible();
    expect((await new AxeBuilder({ page }).analyze()).violations).toEqual([]);
  }
});
