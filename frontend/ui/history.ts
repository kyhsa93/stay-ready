import { expect, type Page } from "@playwright/test";
export const historyCases = {
  recent: "수동 재검사",
  events: "객실 배정 변경",
  older: "추천",
  blocked: "회수",
  cancelled: "취소",
  empty: "처리 이력이 없습니다.",
  error: "이력 다시 조회",
  loading: "이력 조회 중",
};
function entry(
  minute: number,
  kind: string,
  result: string,
  reason: string | null = null,
) {
  return {
    occurredAt: "2026-12-16T15:" + minute + ":00+09:00",
    kind,
    result,
    reason,
    operationKey: null,
    roomChangeId: "change-1",
  };
}
const external = [
  ["pms", "ReservationCancelled", null],
  ["messaging", "GuestNoticeDispatched", "1305"],
  ["access", "AccessGrantPrepared", "1305"],
  ["pms", "AssignmentChanged", "1305"],
  ["access", "AccessGrantRevoked", "1302"],
  ["housekeeping", "RoomConditionChanged", "1302"],
  ["pms", "ReservationChanged", null],
].map(([producer, eventType, roomId], i) => {
  const row = entry(37 - i, "external-event", "received");
  const room = producer === "housekeeping";
  return {
    ...row,
    roomChangeId: null,
    event: {
      producer,
      eventType,
      eventId: "event-" + i,
      receivedAt: row.occurredAt,
      roomId,
      reservationId: room ? null : "A",
      previousRoomId: eventType === "AssignmentChanged" ? "1302" : null,
      cleaned: room ? true : null,
      inspected: room ? true : null,
      outOfService: room ? true : null,
    },
  };
});
const older = [
  entry(32, "room-proposal", "approved", "1205호"),
  entry(31, "room-proposal", "pending", "1205호"),
  entry(30, "room-change", "review", "fault"),
];
const recent = [
  entry(37, "recheck", "ready"),
  ...[
    "guest-notice",
    "access-grant",
    "access-revocation",
    "assignment-change",
  ].map((kind, i) => entry(36 - i, kind, "succeeded")),
];
const blocked = [
  entry(36, "guest-notice", "blocked"),
  entry(35, "access-grant", "blocked"),
  entry(34, "access-revocation", "unknown", "source-unavailable"),
  entry(33, "assignment-change", "permanent-failure", "배정 충돌"),
];
function detail(failed: boolean) {
  const lastCheckedAt = failed
    ? "2026-12-16T15:36:00+09:00"
    : recent[0].occurredAt;
  const met = {
    status: "met",
    lastConfirmedAt: lastCheckedAt,
    reasonCode: null,
  };
  const codes = [
    "overlapping-assignment",
    "source-unavailable",
    "notice-missing",
  ];
  return {
    reservationId: "A",
    roomId: failed ? "1203" : "1205",
    checkInAt: "2026-12-16T16:00:00+09:00",
    lastCheckedAt,
    reservationVersion: failed ? 1 : 2,
    activeRoomChangeId: null,
    readiness: failed ? "not-ready" : "ready",
    priority: failed ? "urgent" : "normal",
    reasonCodes: failed ? codes : [],
    recommendedAction: failed
      ? "객실 배정 충돌과 이전 권한 회수 여부 확인"
      : null,
    conditions: {
      reservation: met,
      housekeeping: met,
      assignment: failed
        ? { ...met, status: "unmet", reasonCode: codes[0] }
        : met,
      access: failed
        ? { status: "unknown", lastConfirmedAt: null, reasonCode: codes[1] }
        : met,
      notice: failed ? { ...met, status: "unmet", reasonCode: codes[2] } : met,
    },
  };
}
export async function checkHistoryDetail(page: Page, mode: string) {
  const info = page.getByRole("region", { name: "입실 정보" });
  if (mode === "cancelled" || mode === "events") {
    await expect(info).toHaveCount(0);
    await expect(page.getByText("예약 취소")).toBeVisible();
    return;
  }
  const failed = mode === "blocked";
  const changed = ["recent", "older", "error"].includes(mode);
  await expect(info).toContainText(changed ? "1205호" : "1203호");
  await expect(info).toContainText(failed ? "미준비" : "준비 완료");
  await expect(info).toContainText(failed ? "긴급" : "일반 대기");
  await expect(info).toContainText(
    changed ? "15:37" : failed ? "15:36" : "15:30",
  );
  if (failed)
    await expect(page.getByRole("region", { name: "준비 조건" })).toContainText(
      "숙박 기간 중 이중 배정",
    );
}
export async function mockHistory(
  page: Page,
  mode: string,
  { persistentError = false } = {},
) {
  if (["recent", "older", "blocked", "error"].includes(mode))
    await page.route("**/api/v1/properties/ga/arrivals/A", (route) =>
      route.fulfill({ json: detail(mode === "blocked") }),
    );

  const reads: string[] = [];
  if (mode === "cancelled" || mode === "events")
    await page.route("**/api/v1/properties/ga/arrivals/A", (route) =>
      route.fulfill({
        status: 404,
        json: { code: "reservation-cancelled", message: "cancelled" },
      }),
    );
  await page.route(
    "**/api/v1/properties/ga/reservations/A/history**",
    (route) => {
      const url = new URL(route.request().url());
      reads.push(url.pathname + url.search);
      if (mode === "loading") return;
      if (mode === "error" && (persistentError || reads.length === 1))
        return route.fulfill({
          status: 503,
          json: { code: "unavailable", message: "retry" },
        });
      const next = url.searchParams.get("cursor") === "next";
      const items =
        mode === "events"
          ? external
          : mode === "cancelled"
            ? [entry(33, "reservation", "cancelled"), ...older]
            : mode === "empty"
              ? []
              : mode === "blocked"
                ? blocked
                : next
                  ? older
                  : recent;
      return route.fulfill({
        json: { items, nextCursor: items === recent ? "next" : null },
      });
    },
  );
  return reads;
}
