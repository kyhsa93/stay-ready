import type { Page } from "@playwright/test";

const longId =
  "SEOUL-BUSINESS-CENTER-RESIDENCE-NORTH-TOWER-GROUP-BOOKING-WINTER";
export const arrivalSamples = [
  { name: "arrivals-long", ready: "예약 " + longId },
  { name: "arrivals-loading", ready: "조회 중" },
  { name: "arrivals-many", ready: "예약 R199" },
].map((sample) => ({ ...sample, path: "/properties/ga/arrivals" }));

export async function mockArrivalSample(page: Page, name: string) {
  if (!arrivalSamples.some((sample) => sample.name === name)) return;
  const many = name === "arrivals-many";
  if (many)
    await page.route("**/api/v1/properties/ga/readiness-summary", (route) =>
      route.fulfill({
        json: {
          localDate: "2026-12-16",
          asOf: "2026-12-16T15:30:00+09:00",
          total: 200,
          ready: 199,
          notReady: 1,
          urgent: 1,
        },
      }),
    );
  await page.route("**/api/v1/properties/ga/arrivals**", (route) => {
    if (name === "arrivals-loading") return;
    const second =
      new URL(route.request().url()).searchParams.get("cursor") === "next";
    const items = Array.from({ length: many ? 100 : 2 }, (_, i) => {
      const index = second ? 100 + i : i;
      return {
        reservationId: many
          ? "R" + String(index).padStart(3, "0")
          : index
            ? "Z"
            : longId,
        roomId: String(1200 + index),
        checkInAt: "2026-12-16T16:00:00+09:00",
        readiness: index ? "ready" : "not-ready",
        priority: index ? "normal" : "urgent",
        reasonCodes: [],
      };
    });
    return route.fulfill({
      json: { items, nextCursor: many && !second ? "next" : null },
    });
  });
}
