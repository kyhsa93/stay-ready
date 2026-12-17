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
    window.dispatchEvent(new Event("offline"));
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
    window.dispatchEvent(new Event("offline"));
    window.dispatchEvent(new Event("online"));
  });
  expect(first.result.current.state.status).toBe("loading");
  expect(second.result.current.state).toMatchObject({
    data: { items: ["새 세션"] },
  });
  expect(get).toHaveBeenCalledTimes(3);
});

it.each(["U02", "U03", "U04", "U05"] as const)(
  "%s 두 구독자가 분당 최대 12회만 조회한다",
  async (operation) => {
    vi.useFakeTimers();
    get.mockResolvedValue({ data: {} });
    const path = { propertyId: "p1", reservationId: "A" };
    function useShared() {
      return useOperatorQuery({ operation, session: "one", params: { path } });
    }
    const first = renderHook(useShared);
    const second = renderHook(useShared);
    await tick(59999);
    expect(get).toHaveBeenCalledTimes(12);
    expect(vi.getTimerCount()).toBe(1);
    first.unmount();
    second.unmount();
    await tick(6000);
    expect(get).toHaveBeenCalledTimes(12);
  },
);

it("SC-02·07 완료 기준 5초 후 고장·복구·주의·긴급을 읽고 응답 대기 중 이전 결과를 보존한다", async () => {
  vi.useFakeTimers();
  get.mockResolvedValueOnce({ data: { items: ["정상"] } });
  const list = renderHook(() => useList());
  let previous = "정상";
  for (const data of ["고장", "복구", "주의", "긴급"]) {
    const result = Promise.withResolvers<unknown>();
    get.mockReturnValueOnce(result.promise);
    const count = get.mock.calls.length;
    await tick(4999);
    expect(get).toHaveBeenCalledTimes(count);
    await tick(1001);
    expect(get).toHaveBeenCalledTimes(count + 1);
    expect(list.result.current.state).toMatchObject({
      data: { items: [previous] },
    });
    await act(async () => result.resolve({ data: { items: [data] } }));
    expect(list.result.current.state).toMatchObject({
      data: { items: [data] },
    });
    previous = data;
  }
});
it("숨김과 오프라인이 모두 해제될 때만 1회 재개한다", async () => {
  vi.useFakeTimers();
  const hidden = vi.spyOn(document, "hidden", "get").mockReturnValue(true);
  try {
    get.mockResolvedValue({ data: {} });
    renderHook(() => useList());
    window.dispatchEvent(new Event("offline"));
    hidden.mockReturnValue(false);
    document.dispatchEvent(new Event("visibilitychange"));
    await tick(9000);
    expect(get).not.toHaveBeenCalled();
    window.dispatchEvent(new Event("online"));
    document.dispatchEvent(new Event("visibilitychange"));
    await tick(0);
    expect(get).toHaveBeenCalledTimes(1);
    hidden.mockReturnValue(true);
    document.dispatchEvent(new Event("visibilitychange"));
    await tick(9000);
    expect(get).toHaveBeenCalledTimes(1);
  } finally {
    hidden.mockRestore();
  }
});
it.each(["U06", "U08"] as const)(
  "%s 복귀해도 최초 기한을 연장하지 않는다",
  async (operation) => {
    vi.useFakeTimers();
    get.mockResolvedValue({
      data:
        operation === "U06" ? { stage: "rechecking" } : { status: "pending" },
    });
    const hook = renderHook(() =>
      useOperatorQuery({
        operation,
        session: "one",
        params: {
          path: {
            propertyId: "p1",
            reservationId: "A",
            changeId: "C",
            checkId: "K",
          },
        },
      }),
    );
    await tick(6999);
    expect(get).toHaveBeenCalledTimes(4);
    window.dispatchEvent(new Event("offline"));
    await tick(52001);
    window.dispatchEvent(new Event("online"));
    await tick(5000);
    expect(get).toHaveBeenCalledTimes(5);
    expect(hook.result.current.state.status).toBe("timeout");
  },
);

it("완료 판정은 이전 U04를 정리하고 동일 URL을 즉시 한 번, 이후 5초마다 한 번 조회한다", async () => {
  vi.useFakeTimers();
  get.mockResolvedValue({ data: { reservationId: "A" } });
  const hook = renderHook(
    (completedChangeId: string | undefined) =>
      useOperatorQuery({
        session: "one",
        operation: "U04",
        completedChangeId,
        params: { path: { propertyId: "p1", reservationId: "A" } },
      }),
    { initialProps: undefined as string | undefined },
  );
  await tick(4000);
  hook.rerender("c");
  await tick(4999);
  expect(get).toHaveBeenCalledTimes(2);
  expect(get.mock.calls[0][1].signal.aborted).toBe(true);
  await tick(10001);
  expect(get).toHaveBeenCalledTimes(5);
  expect(vi.getTimerCount()).toBe(1);
});

it("U04 연속 일시 장애에만 직전 상세를 제공하고 취소로 확정되면 폐기한다", async () => {
  vi.useFakeTimers();
  const data = { reservationId: "A", reservationVersion: 1 };
  get
    .mockResolvedValueOnce({ data })
    .mockResolvedValueOnce({
      response: { status: 503 },
      error: { code: "unavailable" },
    })
    .mockRejectedValueOnce(new Error())
    .mockResolvedValueOnce({
      response: { status: 404 },
      error: { code: "reservation-cancelled" },
    });
  const hook = renderHook(() =>
    useOperatorQuery({
      session: "one",
      operation: "U04",
      params: { path: { propertyId: "p1", reservationId: "A" } },
    }),
  );
  for (const httpStatus of [503, 0]) {
    await tick(5000);
    expect(hook.result.current.state).toMatchObject({
      status: "error",
      httpStatus,
      previous: data,
    });
  }
  await tick(15000);
  expect(hook.result.current.state).toMatchObject({
    status: "error",
    httpStatus: 404,
    previous: undefined,
  });
  expect(get).toHaveBeenCalledTimes(4);
});

it("SC-06 취소 시 이전 이력과 목록 응답을 폐기하고 다른 작업의 기한은 유지한다", async () => {
  const stale = Promise.withResolvers<unknown>();
  const cancelled = Promise.withResolvers<unknown>();
  get
    .mockReturnValueOnce(stale.promise)
    .mockReturnValueOnce(stale.promise)
    .mockReturnValueOnce(stale.promise)
    .mockReturnValueOnce(cancelled.promise)
    .mockResolvedValue({ data: { items: ["최신"] } });
  const list = renderHook(() => useList());
  const path = { propertyId: "p1", reservationId: "A" };
  const history = renderHook(() =>
    useOperatorQuery({ operation: "U05", session: "one", params: { path } }),
  );
  renderHook(useCheck);
  renderHook(() =>
    useOperatorQuery({ operation: "U04", session: "one", params: { path } }),
  );
  await act(async () =>
    cancelled.resolve({
      response: { status: 404 },
      error: { code: "reservation-cancelled" },
    }),
  );
  expect(
    get.mock.calls.slice(0, 4).map((call) => call[1].signal.aborted),
  ).toEqual([true, true, false, false]);
  await act(async () => stale.resolve({ data: { items: ["이전"] } }));
  for (const hook of [list, history])
    expect(hook.result.current.state).toMatchObject({
      data: { items: ["최신"] },
    });
});
