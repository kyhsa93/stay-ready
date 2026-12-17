import type { Page } from "@playwright/test";
export const expiredPages = new WeakSet<Page>();
const met = {
  status: "met",
  lastConfirmedAt: "2026-12-16T15:33:00+09:00",
  reasonCode: null,
};
export const expiredConditions = {
  reservation: met,
  assignment: met,
  housekeeping: met,
  notice: met,
  access: {
    status: "unknown",
    lastConfirmedAt: "2026-12-16T15:26:00+09:00",
    reasonCode: "expired",
  },
};
export const recheckScreens = {
  pending: "입실 준비 재검사 중",
  unknown: "재검사 접수 미확인",
  failed: "재검사 실패 · 원본 시스템 응답 없음",
  superseded: "최신 검사로 대체됨 · c2",
  completed: "확인 정보 만료",
  excluded: "예약 취소 · 재검사 대상 제외",
  interrupted: "조회 재개",
};
export const post = "**/api/v1/properties/ga/arrivals/C/readiness-checks";
export const location =
  "/api/v1/properties/ga/reservations/C/readiness-checks/";
export const pending = {
  id: "c1",
  requestedAt: "2026-12-16T15:32:00+09:00",
  status: "pending",
};
export function outcome(status: string) {
  return {
    ...pending,
    status: status === "excluded" ? "completed" : status,
    ...(status === "failed"
      ? { reasonCode: "source-unavailable" }
      : status === "superseded"
        ? { supersededByCheckId: "c2" }
        : status === "completed" || status === "excluded"
          ? {
              ...(status === "completed"
                ? { conditions: expiredConditions }
                : {}),
              checkedAt: "2026-12-16T15:33:00+09:00",
              readiness: status === "excluded" ? "excluded" : "not-ready",
            }
          : {}),
  };
}
export async function startCheck(page: Page, status: string) {
  await page.route(post, (route) =>
    status === "unknown"
      ? route.abort()
      : route.fulfill({
          status: 201,
          headers: { Location: location + "c1" },
          json: pending,
        }),
  );
  await page.route("**" + location + "c1", (route) => {
    if (status === "completed") expiredPages.add(page);
    return status === "interrupted"
      ? route.abort()
      : route.fulfill({ json: outcome(status) });
  });
  await page.getByRole("button", { name: "입실 준비 재검사" }).click();
}
