import type { Page } from "@playwright/test";
export async function mockProperties(page: Page) {
  const calls: string[] = [];
  await page.route("**/api/v1/properties**", async (route) => {
    const url = new URL(route.request().url());
    calls.push(url.pathname + url.search);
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
    const ga = url.pathname === "/api/v1/properties/ga/arrivals";
    if (!ga && url.pathname !== "/api/v1/properties/na/arrivals")
      return route.abort();
    return route.fulfill({
      json: {
        items: (ga ? ["A", "C"] : ["B"]).map((reservationId, index) => ({
          reservationId,
          roomId: index ? "1207" : "1203",
          checkInAt: "2026-12-16T16:00:00+09:00",
          readiness: reservationId === "A" ? "ready" : "not-ready",
          priority: reservationId === "A" ? "normal" : "urgent",
          reasonCodes: [],
        })),
        nextCursor: null,
      },
    });
  });
  return calls;
}
