import { it, expect } from "vitest";
import { matchesLocation } from "./Recheck";
const target = { propertyId: "ga", reservationId: "A" };
it.each([
  null,
  "/api/v1/properties/na/reservations/A/readiness-checks/c1",
  "/api/v1/properties/ga/reservations/B/readiness-checks/c1",
  "/api/v1/properties/ga/reservations/A/readiness-checks/c2",
])("다른 검사 위치 거부 %s", (location) => {
  expect(matchesLocation(target, "c1", location)).toBe(false);
});
it("검사 위치와 응답 ID 대조", () => {
  expect(
    matchesLocation(
      target,
      "c1",
      "/api/v1/properties/ga/reservations/A/readiness-checks/c1",
    ),
  ).toBe(true);
});
