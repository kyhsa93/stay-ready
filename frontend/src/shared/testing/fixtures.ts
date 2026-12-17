import type { StayReady } from "../api";
type Schemas = StayReady.components["schemas"];
export const property = {
  id: "p1",
  name: "가",
  timeZone: "Asia/Seoul",
} satisfies Schemas["Property"];
export const arrivals = {
  items: [
    {
      reservationId: "A",
      checkInAt: "2026-12-16T16:00:00+09:00",
      roomId: "1203",
      readiness: "ready",
      priority: "normal",
      reasonCodes: [],
    },
  ],
  nextCursor: null,
} satisfies Schemas["ArrivalPage"];
export const empty = {
  items: [],
  nextCursor: null,
} satisfies Schemas["ArrivalPage"];
export const noCandidate = {
  reservationId: "A",
  stage: "blocked",
  blockedReason: "no-eligible-room",
  proposals: [],
  operations: [],
} satisfies Schemas["Change"];
