import type { Page } from "@playwright/test";
export const historyCases = {
  recent: "재검증",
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
export async function mockHistory(page: Page, mode: string) {
  const reads: string[] = [];
  if (mode === "cancelled")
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
      if (mode === "error" && reads.length === 1)
        return route.fulfill({
          status: 503,
          json: { code: "unavailable", message: "retry" },
        });
      const next = url.searchParams.get("cursor") === "next";
      const items =
        mode === "cancelled"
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
