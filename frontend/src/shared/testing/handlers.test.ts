import { it, expect, afterEach, beforeAll, afterAll } from "vitest";
import { setupServer } from "msw/node";
import { arrivalsUrl, operatorHandlers } from "./index";
import { arrivals, empty, noCandidate, property } from "./fixtures";
const server = setupServer();
beforeAll(() => server.listen());
afterEach(() => server.resetHandlers());
afterAll(() => server.close());
it("미등록 출처와 메서드를 차단한다", async () => {
  const blocked: string[] = [];
  server.use(
    ...operatorHandlers("success", (request) =>
      blocked.push(request.method + " " + request.url),
    ),
  );
  await expect(fetch("https://outside.invalid")).rejects.toThrow();
  await expect(fetch(arrivalsUrl, { method: "POST" })).rejects.toThrow();
  expect(blocked).toEqual([
    "GET https://outside.invalid/",
    "POST " + arrivalsUrl,
  ]);
});
it("지점과 후보 없음 응답을 공유한다", async () => {
  server.use(...operatorHandlers("empty"));
  expect(await (await fetch(arrivalsUrl)).json()).toEqual(empty);
  expect(await (await fetch(new URL("../", arrivalsUrl))).json()).toEqual({
    items: [property],
    nextCursor: null,
  });
  expect(
    await (await fetch(new URL("room-changes/c1", arrivalsUrl))).json(),
  ).toEqual(noCandidate);
});
it("첫 실패 후 같은 경로에서 성공한다", async () => {
  server.use(...operatorHandlers("recover"));
  expect((await fetch(arrivalsUrl)).status).toBe(503);
  expect(await (await fetch(arrivalsUrl)).json()).toEqual(arrivals);
});
