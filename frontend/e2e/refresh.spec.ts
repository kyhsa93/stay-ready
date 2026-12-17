import { expect, test } from "@playwright/test";
import { mockProperties } from "../ui/properties";

const path = "/properties/ga/arrivals";
test("SC-02·07 고장·복구와 정비 지연 판정이 7초 이내 반영된다", async ({
  page,
}) => {
  await page.clock.install();
  await mockProperties(page);
  let priority = "normal";
  let calls = 0;
  await page.route("**/api/v1/properties/ga/arrivals?*", (route) => {
    calls++;
    return route.fulfill({
      json: {
        items: [
          {
            reservationId: "A",
            roomId: "1203",
            priority,
            readiness: priority === "normal" ? "ready" : "not-ready",
            reasonCodes: [],
            checkInAt: "2026-12-16T16:00:00+09:00",
          },
        ],
        nextCursor: null,
      },
    });
  });
  await page.goto(path);
  const row = page.getByRole("listitem");
  await expect(row).toContainText("준비 완료");
  for (const [next, label] of [
    ["urgent", "긴급"],
    ["normal", "준비 완료"],
    ["watch", "주의"],
    ["urgent", "긴급"],
  ]) {
    priority = next;
    await page.clock.fastForward(5100);
    await expect(row).toContainText(label, { timeout: 1800 });
  }
  expect(calls).toBe(5);
});

test("SC-11 필터 유지와 오프라인 복귀", async ({ page, context }) => {
  await page.clock.install();
  const calls = await mockProperties(page);
  const url = path + "?priority=urgent&readiness=not-ready";
  await page.goto(url);
  await expect(page.getByRole("listitem")).toHaveCount(1);
  const lists = () => calls.filter((x) => x.includes("/arrivals?"));
  await context.setOffline(true);
  await page.clock.fastForward(11000);
  expect(lists()).toHaveLength(1);
  await context.setOffline(false);
  await expect.poll(() => lists().length).toBe(2);
  await expect(page).toHaveURL(url);
  expect(lists()[1]).toBe(lists()[0]);
  expect(calls.filter((x) => x.includes("readiness-summary?"))).toEqual([]);
});

test("동일 예약은 승인 창을 유지하고 버전 변경은 이전 승인을 차단한다", async ({
  page,
}) => {
  await page.clock.install();
  const calls = await mockProperties(page);
  const writes: string[] = [];
  page.on("request", (req) => {
    if (["POST", "PUT"].includes(req.method())) writes.push(req.method());
  });
  await page.goto(path + "/fault/room-changes/fault");
  await page.getByRole("radio").check();
  await page.getByText("승인 검토").click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  await page.clock.fastForward(5100);
  await expect
    .poll(() => calls.filter((x) => x.endsWith("/arrivals/fault")).length)
    .toBe(2);
  await expect(dialog).toBeVisible();
  await page.route("**/api/v1/properties/ga/arrivals/fault", (route) =>
    route.fulfill({
      json: {
        reservationId: "fault",
        roomId: "1203",
        reservationVersion: 2,
        activeRoomChangeId: "fault",
        reasonCodes: ["fault"],
      },
    }),
  );
  await page.clock.fastForward(5100);
  await expect(page.getByText("선택 가능한 제안 없음")).toBeVisible();
  await expect(dialog).toHaveCount(0);
  expect(calls.filter((x) => x.endsWith("/room-changes/fault"))).toHaveLength(
    1,
  );
  expect(writes).toEqual([]);
});

test("갱신 중 승인 제출 잠금과 결과 미확인을 유지한다", async ({ page }) => {
  await page.clock.install();
  const calls = await mockProperties(page);
  const gate = Promise.withResolvers<void>();
  const requests: string[] = [];
  await page.route("**/approval", async (route) => {
    requests.push(route.request().method());
    await gate.promise;
    await route.abort();
  });
  await page.goto(path + "/fault/room-changes/fault");
  await page.getByRole("radio").check();
  await page.getByText("승인 검토").click();
  await page.getByRole("button", { name: "승인", exact: true }).click();
  await expect(page.getByText("승인 요청 중")).toBeVisible();
  const reads = () => calls.filter((x) => x.endsWith("/arrivals/fault")).length;
  await page.clock.fastForward(5100);
  await expect.poll(reads).toBe(2);
  await expect(page.getByText("승인 요청 중")).toBeVisible();
  gate.resolve();
  const unknown = page.getByText("승인 결과 미확인");
  await expect(unknown).toBeVisible();
  await page.clock.fastForward(5100);
  await expect.poll(reads).toBe(3);
  await expect(unknown).toBeVisible();
  await expect(page.getByRole("radio")).toHaveCount(0);
  expect(requests).toEqual(["PUT", "GET"]);
});

test("완료 후 활성 변경이 해제되어도 최종 판정을 유지하고 U04만 한 번씩 갱신한다", async ({
  page,
}) => {
  await page.clock.install();
  const calls = await mockProperties(page);
  await page.goto(path + "/progress-ready/room-changes/progress-ready");
  const verdict = page.getByText("준비 완료", { exact: true });
  await expect(verdict).toBeVisible();
  const reads = () =>
    calls.filter((x) => x.endsWith("/arrivals/progress-ready")).length;
  expect(reads()).toBe(2);
  for (const count of [3, 4]) {
    const response = page.waitForResponse((r) =>
      r.url().endsWith("/arrivals/progress-ready"),
    );
    await page.clock.fastForward(5100);
    await (await response).finished();
    await expect(verdict).toBeVisible();
    await expect(page.getByText("변경 처리 완료")).toBeVisible();
    expect(reads()).toBe(count);
  }
  expect(
    calls.filter((x) => x.endsWith("/room-changes/progress-ready")),
  ).toHaveLength(1);
});
for (const change of [true, false]) {
  test(
    "취소 시 기존 조작을 제거하고 주소 필터 유지 " + (change ? "변경" : "상세"),
    async ({ page }) => {
      await page.clock.install();
      await mockProperties(page);
      const url =
        path +
        "/fault" +
        (change ? "/room-changes/fault" : "") +
        "?priority=urgent&readiness=not-ready";
      await page.goto(url);
      if (change) {
        await page.getByRole("radio").check();
        await page.getByText("승인 검토").click();
        await expect(page.getByRole("dialog")).toBeVisible();
      } else await expect(page.getByText("객실 변경 확인 →")).toBeVisible();
      await page.route("**/api/v1/properties/ga/arrivals/fault", (route) =>
        route.fulfill({
          status: 404,
          json: { code: "reservation-cancelled", message: "cancelled" },
        }),
      );
      await page.clock.fastForward(5100);
      await expect(page.getByText("예약 취소")).toBeVisible();
      await expect(page.getByRole("dialog")).toHaveCount(0);
      await expect(page.getByRole("radio")).toHaveCount(0);
      await expect(page).toHaveURL(url);
    },
  );
}
for (const failure of ["503", "network"]) {
  test("승인 검토 중 U04 일시 장애와 복구 " + failure, async ({ page }) => {
    await page.clock.install();
    const calls = await mockProperties(page);
    const writes: string[] = [];
    page.on("request", (req) => {
      if (req.method() === "PUT") writes.push(req.url());
    });
    await page.goto(path + "/fault/room-changes/fault");
    await page.getByRole("radio").check();
    await page.getByText("승인 검토").click();
    const dialog = page.getByRole("dialog");
    const confirm = dialog.getByRole("button", { name: "승인", exact: true });
    await expect(confirm).toBeEnabled();
    await page.route(
      "**/api/v1/properties/ga/arrivals/fault",
      (route) =>
        failure === "503"
          ? route.fulfill({
              status: 503,
              json: { code: "unavailable", message: "retry" },
            })
          : route.abort(),
      { times: 1 },
    );
    await page.clock.fastForward(5100);
    await expect(confirm).toBeDisabled();
    await expect(dialog).toContainText("최신 예약 확인 후");
    await confirm.dispatchEvent("click");
    await page.clock.fastForward(5100);
    await expect(confirm).toBeEnabled();
    await expect(dialog).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("radio")).toBeChecked();
    expect(calls.filter((x) => x.endsWith("/room-changes/fault"))).toHaveLength(
      1,
    );
    expect(writes).toEqual([]);
  });
}
test("U04 장애 복구 후 U06 최초 60초 기한 유지", async ({ page }) => {
  await page.clock.install();
  const calls = await mockProperties(page);
  await page.goto(path + "/progress-checking/room-changes/progress-checking");
  const checking = page.getByText("재검증 중");
  await expect(checking).toBeVisible();
  await page.route(
    "**/api/v1/properties/ga/arrivals/progress-checking",
    (route) =>
      route.fulfill({
        status: 503,
        json: { code: "unavailable", message: "retry" },
      }),
    { times: 1 },
  );
  const fail = page.waitForResponse((r) => r.status() === 503);
  await page.clock.fastForward(5100);
  await (await fail).finished();
  await expect(checking).toBeVisible();
  const ok = page.waitForResponse(
    (r) => r.url().endsWith("/arrivals/progress-checking") && r.ok(),
  );
  await page.clock.fastForward(5100);
  await (await ok).finished();
  await expect(checking).toBeVisible();
  await page.clock.fastForward(50100);
  await expect(page.getByText("결과 미확인")).toBeVisible({ timeout: 1500 });
  const changes = () =>
    calls.filter((x) => x.endsWith("/room-changes/progress-checking")).length;
  const count = changes();
  await page.clock.fastForward(11000);
  await expect(page.getByText("결과 미확인")).toBeVisible();
  expect(changes()).toBe(count);
});
