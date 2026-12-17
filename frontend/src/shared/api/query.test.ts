import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { clearSession, invalidateProperty, useOperatorQuery } from "./query";

const get = vi.hoisted(() => vi.fn());
vi.mock("./operator", () => ({ operatorClient: { GET: get } }));

afterEach(() => {
  cleanup();
  get.mockReset();
  vi.useRealTimers();
});

function useList(propertyId = "p1", session = "one", cursor?: string) {
  return useOperatorQuery({
    operation: "U03",
    session,
    params: { path: { propertyId }, query: { priority: "urgent", cursor } },
  });
}

it("지점 전환 후 이전 응답을 무시하고 재접속 시 최신 목록을 조회한다", async () => {
  const old = Promise.withResolvers<unknown>();
  get
    .mockReturnValueOnce(old.promise)
    .mockResolvedValueOnce({ data: { items: ["나"] } })
    .mockResolvedValueOnce({ data: { items: ["다음 날"] } });
  const hook = renderHook((p: string) => useList(p), { initialProps: "p1" });
  await act(async () => hook.rerender("p2"));
  expect(get.mock.calls[0][1].signal.aborted).toBe(true);
  await act(async () => old.resolve({ data: { items: ["가"] } }));
  expect(hook.result.current.state).toMatchObject({ data: { items: ["나"] } });
  await act(async () => {
    window.dispatchEvent(new Event("online"));
  });
  expect(hook.result.current.state).toMatchObject({
    data: { items: ["다음 날"] },
  });
});

it("동일 조회는 공유하고 취소 시 같은 세션과 지점의 모든 페이지를 갱신한다", () => {
  get.mockReturnValue(new Promise(() => {}));
  const first = renderHook(() => useList());
  renderHook(() => useList());
  renderHook(() => useList("p1", "one", "2"));
  renderHook(() => useList("p1", "two"));
  renderHook(() => useList("p2"));
  renderHook(() =>
    useOperatorQuery({
      operation: "U03",
      session: "one",
      params: { path: { propertyId: "p1" } },
    }),
  );
  for (const reservationId of ["A", "B"])
    renderHook(() =>
      useOperatorQuery({
        operation: "U04",
        session: "one",
        params: { path: { propertyId: "p1", reservationId } },
      }),
    );
  expect(get).toHaveBeenCalledTimes(7);
  first.unmount();
  expect(get.mock.calls[0][1].signal.aborted).toBe(false);
  act(() => invalidateProperty("one", "p1", "A"));
  expect(get).toHaveBeenCalledTimes(11);
  expect(
    get.mock.calls.slice(0, 7).map((call) => call[1].signal.aborted),
  ).toEqual([true, true, false, false, true, true, false]);
});

function useCheck() {
  return useOperatorQuery({
    operation: "U08",
    session: "one",
    params: { path: { propertyId: "p1", reservationId: "A", checkId: "k" } },
  });
}
async function tick(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}
it.each(["completed", "error", "exit", "timeout"])(
  "검사 조회 종료 %s",
  async (reason) => {
    vi.useFakeTimers();
    get.mockResolvedValue({ data: { status: "pending" } });
    const hook = renderHook(useCheck);
    await tick(1999);
    expect(get).toHaveBeenCalledTimes(1);
    if (reason === "completed")
      get.mockResolvedValueOnce({ data: { status: "completed" } });
    if (reason === "error") get.mockRejectedValueOnce(new Error());
    if (reason === "exit") hook.unmount();
    await tick(65000);
    expect(get).toHaveBeenCalledTimes(
      reason === "timeout" ? 30 : reason === "exit" ? 1 : 2,
    );
    if (reason !== "exit")
      expect(hook.result.current.state.status).toBe(
        reason === "completed" ? "success" : reason,
      );
  },
);
it("변경 진행 중에만 다음 조회를 예약한다", async () => {
  vi.useFakeTimers();
  get
    .mockResolvedValueOnce({ data: { stage: "rechecking" } })
    .mockResolvedValueOnce({ data: { stage: "blocked" } });
  renderHook(() =>
    useOperatorQuery({
      operation: "U06",
      session: "one",
      params: { path: { propertyId: "p1", changeId: "c" } },
    }),
  );
  await tick(65000);
  expect(get).toHaveBeenCalledTimes(2);
});

it("인증 만료 세션만 제거하고 이전 응답과 재접속을 무시한다", async () => {
  const old = Promise.withResolvers<unknown>();
  get
    .mockReturnValueOnce(old.promise)
    .mockResolvedValue({ data: { items: ["새 세션"] } });
  const first = renderHook(() => useList());
  const second = renderHook(() => useList("p1", "two"));
  await act(async () => clearSession("one"));
  expect(get.mock.calls[0][1].signal.aborted).toBe(true);
  await act(async () => old.resolve({ data: { items: ["만료"] } }));
  await act(async () => {
    window.dispatchEvent(new Event("online"));
  });
  expect(first.result.current.state.status).toBe("loading");
  expect(second.result.current.state).toMatchObject({
    data: { items: ["새 세션"] },
  });
  expect(get).toHaveBeenCalledTimes(3);
});
