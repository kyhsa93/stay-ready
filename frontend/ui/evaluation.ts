import type { StayReady } from "../src/shared/api";
type Report = StayReady.components["schemas"]["Report"];
export function sample(zero = false): Report {
  function metric(n: number, d: number) {
    return zero
      ? { numerator: 0, denominator: 0, value: null }
      : { numerator: n, denominator: d, value: n / d };
  }
  return {
    runId: "run1",
    sampleSize: zero ? 0 : 10,
    comparisons: (["full-review", "exception-review"] as const).map(
      (method) => ({
        method,
        reviewSeconds: 60,
        exceptionFraction: 0.4,
        metrics: {
          "on-time-readiness": metric(8, 10),
          "review-time-reduction": metric(
            method === "full-review" ? 0 : 80,
            100,
          ),
          "automatic-resolution": metric(2, 4),
          "miss-rate": metric(1, 4),
          "false-alarm-rate": metric(1, 6),
        },
      }),
    ),
    cases: zero
      ? []
      : [
          {
            reservationId: "A",
            problemId: null,
            kind: "wrong-room-notice",
            expected: "1205호",
            observed: "1203호",
            occurredAt: "2026-12-16T15:30:00+09:00",
          },
          {
            reservationId: "C",
            problemId: "P2",
            kind: "miss",
            expected: "탐지",
            observed: "누락",
            occurredAt: "2026-12-16T15:31:00+09:00",
          },
        ],
  };
}
