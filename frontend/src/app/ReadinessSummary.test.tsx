import { afterEach, it, expect, vi } from "vitest";
import { act, cleanup, render, screen } from "@testing-library/react";
import { SummaryView, ReadinessSummary } from "./ReadinessSummary";
const get = vi.hoisted(() => vi.fn());
vi.mock("../shared/api/operator", () => ({ operatorClient: { GET: get } }));
const summary = {
  localDate: "2026-12-16",
  asOf: "2026-12-16T14:59:59Z",
  total: 2,
  ready: 1,
  notReady: 1,
  urgent: 1,
};
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  get.mockReset();
});
it.each([
  ["14:00:00", 0],
  ["14:00:01", 0],
  ["15:30:00", 1],
] as const)(
  "정비 미완료 유지와 긴급 집계를 %s에 독립적으로 표시한다",
  (time, urgent) => {
    render(
      <SummaryView
        timeZone="Asia/Seoul"
        propertyId="ga"
        summary={{ ...summary, urgent, asOf: "2026-12-16T" + time + "+09:00" }}
      />,
    );
    const text = screen.getByRole("region").textContent;
    for (const label of [
      "전체 2건",
      "준비 완료 1건",
      "미준비 1건",
      "긴급 " + urgent + "건",
    ])
      expect(text).toContain(label);
  },
);
it("서울 자정에 집계를 한 번 갱신한다", async () => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date("2026-12-16T14:59:59Z"));
  get.mockResolvedValueOnce({ data: summary }).mockResolvedValueOnce({
    data: {
      ...summary,
      localDate: "2026-12-17",
      asOf: "2026-12-16T15:00:00Z",
    },
  });
  await act(async () => {
    render(
      <ReadinessSummary
        propertyId="ga"
        session="operator"
        timeZone="Asia/Seoul"
      />,
    );
  });
  expect(screen.getByText("2026-12-16")).toBeTruthy();
  await act(async () => {
    await vi.advanceTimersByTimeAsync(999);
  });
  expect(get).toHaveBeenCalledTimes(1);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(1);
  });
  expect(screen.getByText("2026-12-17")).toBeTruthy();
  expect(get).toHaveBeenCalledTimes(2);
});
