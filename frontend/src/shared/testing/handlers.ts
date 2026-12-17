import { http, HttpResponse } from "msw";
import { arrivals, empty, noCandidate, property } from "./fixtures";
const baseUrl = "https://stayready.invalid";
const properties = baseUrl + "/api/v1/properties";
export const arrivalsUrl = properties + "/" + property.id + "/arrivals";
export function operatorHandlers(
  mode: "empty" | "success" | "recover",
  onBlocked?: (request: Request) => void,
) {
  let failed = false;
  return [
    http.get(properties, () =>
      HttpResponse.json({ items: [property], nextCursor: null }),
    ),
    http.get(arrivalsUrl, () => {
      if (mode === "recover" && !failed) {
        failed = true;
        return HttpResponse.json(
          { code: "service-unavailable", message: "조회 실패" },
          { status: 503 },
        );
      }
      return HttpResponse.json(mode === "empty" ? empty : arrivals);
    }),
    http.get(properties + "/" + property.id + "/room-changes/c1", () =>
      HttpResponse.json(noCandidate),
    ),
    http.all("*", ({ request }) => {
      onBlocked?.(request);
      return HttpResponse.error();
    }),
  ];
}
