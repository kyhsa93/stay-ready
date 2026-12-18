import type { Page } from "@playwright/test";
export const sample = {
  producer: "housekeeping",
  eventId: "e1",
  eventType: "RoomConditionChanged",
  receivedAt: "2026-12-16T15:32:00+09:00",
  roomId: "1203",
  reservationId: null,
  cleaned: false,
  inspected: true,
  outOfService: false,
};
export async function notifications(page: Page, mode: string) {
  await page.route("**/notifications", (route) =>
    mode === "error"
      ? route.fulfill({
          status: 503,
          json: { code: "unavailable", message: "실패" },
        })
      : route.fulfill({
          json: {
            items:
              mode === "empty"
                ? []
                : [
                    sample,
                    {
                      ...sample,
                      producer: "access",
                      eventType: "AccessGrantPrepared",
                      reservationId: "A",
                      roomId: "1205",
                      receivedAt: "2026-12-16T15:30:00+09:00",
                    },
                  ],
          },
        }),
  );
}
