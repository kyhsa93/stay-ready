import { expiredConditions, expiredPages } from "./recheck";
import { progressChange } from "./progress";
import type { Page } from "@playwright/test";
export async function mockProperties(page: Page) {
  const calls: string[] = [];
  await page.route("**/api/v1/properties**", async (route) => {
    const url = new URL(route.request().url());
    calls.push(url.pathname + url.search);
    if (url.pathname.endsWith("/notifications"))
      return route.fulfill({ json: { items: [] } });
    const second = url.searchParams.get("cursor") === "next";
    if (url.pathname === "/api/v1/properties") {
      return route.fulfill({
        json: {
          items: [
            {
              name: second ? "나" : "가",
              id: second ? "na" : "ga",
              timeZone: "Asia/Seoul",
            },
          ],
          nextCursor: second ? null : "next",
        },
      });
    }
    if (url.pathname.endsWith("/readiness-summary")) {
      const first = url.pathname === "/api/v1/properties/ga/readiness-summary";
      return route.fulfill({
        json: {
          localDate: "2026-12-16",
          asOf: "2026-12-16T15:30:00+09:00",
          total: first ? 2 : 1,
          ready: first ? 1 : 0,
          notReady: 1,
          urgent: 1,
        },
      });
    }
    if (url.pathname.includes("/room-changes/")) {
      const id = url.pathname.split("/").at(-1);
      if (id?.startsWith("progress-"))
        return route.fulfill({ json: progressChange(id) });
      if (id === "error" || id === "gone")
        return route.fulfill({
          status: id === "gone" ? 404 : 503,
          json: { code: "failure", message: "retry" },
        });
      return route.fulfill({
        json: {
          reservationId: id === "mismatch" ? "A" : id,
          stage: ["empty", "unverified", "blocked"].includes(id ?? "")
            ? "blocked"
            : "review",
          blockedReason:
            id === "empty"
              ? "no-eligible-room"
              : id === "unverified"
                ? "candidate-source-unknown"
                : id === "blocked"
                  ? "assignment-superseded"
                  : null,
          operations: [
            {
              kind: "access-revocation",
              status: "in-flight",
              lastUpdatedAt: "2026-12-16T15:31:00+09:00",
            },
          ],
          proposals:
            id === "empty" || id === "unverified"
              ? []
              : [
                  {
                    id: "P",
                    roomId: "r5",
                    roomLabel: "1205호",
                    expectedReservationVersion: 1,
                    status: "pending",
                  },
                ],
        },
      });
    }
    const detail = url.pathname.match(/\/arrivals\/([^/]+)$/);
    if (detail) {
      const id = detail[1];
      if (id === "missing")
        return route.fulfill({
          status: 404,
          json: { code: "not-found", message: "대상 없음" },
        });
      const final =
        ["progress-ready", "progress-withdrawn"].includes(id) &&
        calls.filter((call) => call === url.pathname).length > 1;
      const ready = id === "A" || (final && id === "progress-ready");
      const expired = id === "C" && expiredPages.has(page);
      const unknown = id === "unknown";
      const reason = ready
        ? null
        : unknown
          ? "source-unavailable"
          : "inspection-incomplete";
      const met = {
        status: "met",
        lastConfirmedAt: "2026-12-16T15:29:00+09:00",
        reasonCode: null,
      };
      return route.fulfill({
        json: {
          reservationId: id,
          roomId: final ? "1205" : id === "C" ? "1207" : "1203",
          checkInAt: "2026-12-16T16:00:00+09:00",
          lastCheckedAt: expired
            ? "2026-12-16T15:33:00+09:00"
            : final
              ? "2026-12-16T15:34:00+09:00"
              : "2026-12-16T15:30:00+09:00",
          reservationVersion: 1,
          activeRoomChangeId: final
            ? null
            : id.startsWith("progress-")
              ? id
              : [
                    "fault",
                    "empty",
                    "unverified",
                    "blocked",
                    "error",
                    "mismatch",
                    "gone",
                  ].includes(id)
                ? id
                : null,
          readiness: ready ? "ready" : "not-ready",
          priority: ready ? "normal" : "urgent",
          reasonCodes: expired
            ? ["expired"]
            : id === "fault" || id === "empty"
              ? ["fault"]
              : reason
                ? [reason]
                : [],
          recommendedAction: expired
            ? "출입 권한 확인"
            : ready
              ? null
              : unknown
                ? "이전 권한 회수 확인"
                : "객실 검수 요청",
          conditions: expired
            ? expiredConditions
            : {
                reservation: met,
                assignment: met,
                housekeeping:
                  ready || unknown
                    ? met
                    : { ...met, status: "unmet", reasonCode: reason },
                access: unknown
                  ? {
                      status: "unknown",
                      lastConfirmedAt: "2026-12-16T15:26:00+09:00",
                      reasonCode: reason,
                    }
                  : met,
                notice: met,
              },
        },
      });
    }
    const ga = url.pathname === "/api/v1/properties/ga/arrivals";
    if (!ga && url.pathname !== "/api/v1/properties/na/arrivals")
      return route.abort();
    return route.fulfill({
      json: {
        items: (ga ? ["A", "C"] : ["B"])
          .map((reservationId, index) => ({
            reservationId,
            roomId: index ? "1207" : "1203",
            checkInAt: "2026-12-16T16:00:00+09:00",
            readiness: reservationId === "A" ? "ready" : "not-ready",
            priority: reservationId === "A" ? "normal" : "urgent",
            reasonCodes: [],
          }))
          .filter((row) =>
            ["priority", "readiness"].every(
              (field) =>
                !url.searchParams.has(field) ||
                url.searchParams.get(field) ===
                  row[field as "priority" | "readiness"],
            ),
          ),
        nextCursor: null,
      },
    });
  });
  return calls;
}
