import { expect, it, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import Home from "./page";
import ErrorBoundary from "./error";
import { afterEach } from "vitest";
import { cleanup } from "@testing-library/react";
import { PropertyAccess } from "./PropertyAccess";
vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(),
}));
const get = vi.hoisted(() => vi.fn());
vi.mock("../shared/api/operator", () => ({ operatorClient: { GET: get } }));
afterEach(() => {
  cleanup();
  get.mockReset();
});
const pages = {
  data: {
    items: [
      { id: "ga", name: "가", timeZone: "Asia/Seoul" },
      { id: "na", name: "나", timeZone: "Asia/Seoul" },
    ],
    nextCursor: null,
  },
};
it("다음 페이지의 지점을 경로에 연결한다", async () => {
  const [a, b] = pages.data.items;
  get
    .mockResolvedValueOnce({ data: { items: [a], nextCursor: "next" } })
    .mockResolvedValueOnce({ data: { items: [b], nextCursor: null } });
  render(<Home />);
  expect(
    (await screen.findByRole("link", { name: /지점 나/ })).getAttribute("href"),
  ).toBe("/properties/na/arrivals");
  expect(get.mock.calls[1][1].params.query.cursor).toBe("next");
});
it("허용되지 않은 지점의 예약은 조회하지 않는다", async () => {
  get.mockResolvedValueOnce(pages);
  render(<PropertyAccess propertyId="other" />);
  expect(await screen.findByText("접근 불가")).toBeTruthy();
  expect(get).toHaveBeenCalledTimes(1);
});
it("지점을 바꾸면 이전 예약이 즉시 사라진다", async () => {
  const row = {
    roomId: "1203",
    checkInAt: "2026-12-16T16:00:00+09:00",
    reasonCodes: [],
    reservationId: "A",
    readiness: "ready",
    priority: "normal",
  };
  const next = Promise.withResolvers<unknown>();
  const counts = {
    data: {
      localDate: "2026-12-16",
      asOf: "2026-12-16T15:30:00+09:00",
      total: 2,
      ready: 1,
      notReady: 1,
      urgent: 1,
    },
  };
  get
    .mockResolvedValueOnce(pages)
    .mockResolvedValueOnce({ data: { items: [] } })
    .mockResolvedValueOnce(counts)
    .mockResolvedValueOnce({
      data: {
        items: [
          row,
          {
            ...row,
            reservationId: "C",
            roomId: "1207",
            readiness: "not-ready",
            priority: "urgent",
            reasonCodes: ["cleaning-incomplete", "unknown-code"],
          },
        ],
      },
    })
    .mockResolvedValueOnce({ data: { items: [] } })
    .mockResolvedValueOnce(counts)
    .mockReturnValueOnce(next.promise);
  const view = render(<PropertyAccess propertyId="ga" />);
  expect(await screen.findAllByRole("listitem")).toHaveLength(2);
  expect(screen.getByText("1203호")).toBeTruthy();
  expect(screen.getByText("청소 미완료 · 사유 확인 필요")).toBeTruthy();
  expect(screen.queryByText(/cleaning-incomplete|unknown-code/)).toBeNull();
  view.rerender(<PropertyAccess propertyId="na" />);
  expect(screen.queryByText("예약 A")).toBeNull();
  expect(screen.queryByText("1203호")).toBeNull();
  expect(screen.getAllByText("조회 중")[0]).toBeTruthy();
  next.resolve({ data: { items: [{ ...row, reservationId: "B" }] } });
  expect(await screen.findByText("예약 B")).toBeTruthy();
  expect(screen.getByText("준비 완료", { selector: "li span" })).toBeTruthy();
  expect(screen.getAllByRole("listitem")).toHaveLength(1);
});
it("오류 복구를 한 번 요청한다", () => {
  const reset = vi.fn();
  render(<ErrorBoundary reset={reset} />);
  fireEvent.click(screen.getByText("다시 시도"));
  expect(reset).toHaveBeenCalledTimes(1);
});

import { filtersFrom } from "./ArrivalList";
it("잘못된 필터와 이전 커서를 버린다", () => {
  expect(
    filtersFrom(new URLSearchParams("priority=bad&readiness=ready&cursor=old")),
  ).toEqual({ readiness: "ready" });
  expect(
    filtersFrom(new URLSearchParams("priority=watch&readiness=bad")),
  ).toEqual({ priority: "watch" });
});

it("홈에서 이동할 때 새 권한을 확인하기 전에 예약을 조회하지 않는다", async () => {
  get
    .mockResolvedValueOnce(pages)
    .mockResolvedValueOnce({ data: { items: [], nextCursor: null } });
  render(<Home />);
  await screen.findByRole("link", { name: /지점 가/ });
  render(<PropertyAccess propertyId="ga" />);
  expect(await screen.findByText("접근 불가")).toBeTruthy();
  expect(get.mock.calls.map(([url]) => url)).toEqual([
    "/api/v1/properties",
    "/api/v1/properties",
  ]);
});
