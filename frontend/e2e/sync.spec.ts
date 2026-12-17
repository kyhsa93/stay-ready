import { test, expect } from "@playwright/test";
import { mockProperties } from "../ui/properties";
import { startCheck } from "../ui/recheck";
const path = "/properties/ga/arrivals";
test("SC-06 취소 후 조작 제거와 이력·목록·집계 동기화", async ({ page }) => {
  await page.clock.install();
  await mockProperties(page);
  await page.goto(path + "/A");
  await expect(
    page.getByRole("button", { name: "입실 준비 재검사" }),
  ).toBeVisible();
  await page.route("**/ga/arrivals/A", (route) =>
    route.fulfill({
      status: 404,
      json: { code: "reservation-cancelled", message: "취소" },
    }),
  );
  await page.route("**/ga/reservations/A/history**", (route) =>
    route.fulfill({
      json: {
        items: [
          {
            kind: "reservation",
            result: "cancelled",
            occurredAt: "2026-12-16T15:33:00+09:00",
            reason: null,
            operationKey: null,
            roomChangeId: null,
          },
        ],
        nextCursor: null,
      },
    }),
  );
  await page.clock.fastForward(5100);
  await expect(page.getByRole("heading", { name: "예약 취소" })).toBeVisible();
  await expect(
    page.getByRole("button", { name: "입실 준비 재검사" }),
  ).toHaveCount(0);
  await page.getByText("이력 보기").click();
  await expect(page.getByRole("listitem")).toContainText("취소");
  await page.route("**/ga/readiness-summary", (route) =>
    route.fulfill({
      json: {
        localDate: "2026-12-16",
        asOf: "2026-12-16T15:34:00+09:00",
        total: 1,
        ready: 0,
        notReady: 1,
        urgent: 1,
      },
    }),
  );
  await page.route("**/ga/arrivals?*", (route) =>
    route.fulfill({
      json: {
        items: [
          {
            reservationId: "C",
            roomId: "1207",
            priority: "urgent",
            readiness: "not-ready",
            reasonCodes: [],
            checkInAt: "2026-12-16T16:00:00+09:00",
          },
        ],
        nextCursor: null,
      },
    }),
  );
  await page.getByText("← 입실 목록").click();
  await expect(page.getByLabel("입실 준비 현황")).toContainText("전체 1건");
  await expect(page.getByRole("listitem")).toHaveCount(1);
  await expect(page.getByRole("listitem")).toContainText("예약 C");
});
test("SC-30 완료 후 최신 검사 시각과 이력을 확인하고 목록으로 복귀한다", async ({
  page,
}) => {
  await mockProperties(page);
  await page.goto(path + "/C");
  await startCheck(page, "completed");
  await expect(page.getByLabel("입실 정보")).toContainText("15:33");
  await page.route("**/ga/reservations/C/history**", (route) =>
    route.fulfill({
      json: {
        items: [
          {
            kind: "recheck",
            result: "not-ready",
            occurredAt: "2026-12-16T15:33:00+09:00",
            reason: null,
            operationKey: null,
            roomChangeId: null,
          },
        ],
        nextCursor: null,
      },
    }),
  );
  await page.getByText("이력 보기").click();
  await expect(page.getByRole("region", { name: "처리 이력" })).toContainText(
    "15:33",
  );
  await page.getByText("← 입실 목록").click();
  await expect(page.getByLabel("입실 준비 현황")).toContainText("미준비 1건");
  await expect(
    page.getByRole("listitem").filter({ hasText: "예약 C" }),
  ).toContainText("미준비");
});
test("SC-11 지점 전환 뒤 늦게 도착한 이전 목록 응답은 폐기한다", async ({
  page,
}) => {
  await mockProperties(page);
  const gate = Promise.withResolvers<void>();
  const began = Promise.withResolvers<void>();
  await page.route("**/ga/arrivals?*", async (route) => {
    began.resolve();
    await gate.promise;
    await route.fallback();
  });
  await page.goto(path);
  await began.promise;
  await page.getByText("← 지점 선택").click();
  await page.getByRole("link", { name: /지점 나/ }).click();
  await expect(page.getByText("예약 B")).toBeVisible();
  gate.resolve();
  await expect(page.getByRole("listitem")).toHaveCount(1);
  await expect(page.getByRole("listitem")).toContainText("예약 B");
});
test("SC-02 승인 후 최종 판정과 목록·집계를 같은 객실로 갱신한다", async ({
  page,
}) => {
  await mockProperties(page);
  const id = "progress-ready";
  let approved = false;
  await page.route("**/ga/room-changes/" + id, (route) =>
    approved
      ? route.fallback()
      : route.fulfill({
          json: {
            reservationId: id,
            stage: "review",
            blockedReason: null,
            operations: [],
            proposals: [
              {
                id: "P",
                roomId: "1205",
                roomLabel: "1205호",
                expectedReservationVersion: 1,
                status: "pending",
              },
            ],
          },
        }),
  );
  await page.route("**/approval", (route) => {
    approved = true;
    return route.fulfill({
      status: 201,
      json: {
        changeId: id,
        proposalId: "P",
        roomId: "1205",
        expectedReservationVersion: 1,
        approvedAt: "2026-12-16T15:32:00+09:00",
        changeHref: "/api/v1/properties/ga/room-changes/" + id,
      },
    });
  });
  await page.goto(path + "/" + id + "/room-changes/" + id);
  await page.getByRole("radio").check();
  await page.getByText("승인 검토").click();
  await page.getByRole("button", { name: "승인", exact: true }).click();
  await expect(page.getByRole("heading", { name: "준비 완료" })).toBeVisible();
  await page.getByText("← 예약 상세").click();
  await expect(page.getByLabel("입실 정보")).toContainText("1205호");
  await page.route("**/ga/readiness-summary", (route) =>
    route.fulfill({
      json: {
        localDate: "2026-12-16",
        asOf: "2026-12-16T15:34:00+09:00",
        total: 1,
        ready: 1,
        notReady: 0,
        urgent: 0,
      },
    }),
  );
  await page.route("**/ga/arrivals?*", (route) =>
    route.fulfill({
      json: {
        items: [
          {
            reservationId: id,
            roomId: "1205",
            priority: "normal",
            readiness: "ready",
            reasonCodes: [],
            checkInAt: "2026-12-16T16:00:00+09:00",
          },
        ],
        nextCursor: null,
      },
    }),
  );
  await page.getByText("← 입실 목록").click();
  await expect(page.getByLabel("입실 준비 현황")).toContainText(
    "준비 완료 1건",
  );
  await expect(page.getByRole("listitem")).toContainText("1205호");
  await expect(page.getByRole("listitem")).toContainText("준비 완료");
});
test("SC-13 서울 자정에 이전 날짜의 집계와 목록을 함께 교체한다", async ({
  page,
}) => {
  await page.clock.install({ time: new Date("2026-12-16T14:59:00Z") });
  await mockProperties(page);
  await page.goto(path);
  await expect(page.getByRole("listitem")).toHaveCount(2);
  await page.route("**/ga/readiness-summary", (route) =>
    route.fulfill({
      json: {
        localDate: "2026-12-17",
        asOf: "2026-12-17T00:00:00+09:00",
        total: 0,
        ready: 0,
        notReady: 0,
        urgent: 0,
      },
    }),
  );
  await page.route("**/ga/arrivals?*", (route) =>
    route.fulfill({ json: { items: [], nextCursor: null } }),
  );
  await page.clock.fastForward(61000);
  await expect(page.getByLabel("입실 준비 현황")).toContainText("2026-12-17");
  await expect(page.getByLabel("입실 준비 현황")).toContainText("전체 0건");
  await expect(page.getByText("조건에 맞는 예약이 없습니다")).toBeVisible();
});
