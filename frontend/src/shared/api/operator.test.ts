import { afterEach, expect, it, vi } from "vitest";
import { forwardOperator } from "./operator";

const compose = "http://backend:8080";
const loopback = "http://127.0.0.1:8080";
const host = "127.0.0.1:32821";
const source = "http://" + host;

afterEach(() => {
  vi.unstubAllGlobals();
});

it.each([
  [compose, host, source, true],
  [compose, "localhost:3000", "http://localhost:3000", true],
  [compose, "localhost", "http://localhost", true],
  [compose, host, "", false],
  [compose, "", source, false],
  [compose, host, "http://127.0.0.1:3000", false],
  [compose, host, "https://" + host, false],
  [compose, host, "http://0.0.0.0:3000", false],
  [compose, "localhost.example", "http://localhost.example", false],
  [compose, "127.0.0.1:99999", "http://127.0.0.1:99999", false],
  [loopback, host, source, false],
  [loopback, "0.0.0.0:3000", "http://0.0.0.0:3000", true],
] as const)(
  "승인 요청 출처 %s %s %s",
  async (backend, authority, origin, allowed) => {
    const send = vi.fn().mockRejectedValue(new Error("모의 연결 중단"));
    vi.stubGlobal("fetch", send);
    const headers = new Headers({ "X-Forwarded-Host": host });
    if (authority) headers.set("Host", authority);
    if (origin) headers.set("Origin", origin);
    const request = new Request(
      "http://0.0.0.0:3000/api/v1/properties/p1/room-changes/C/proposals/P/approval",
      {
        method: "PUT",
        headers,
        body: JSON.stringify({ expectedReservationVersion: 12 }),
      },
    );
    const response = await forwardOperator(request, backend, "mock");
    expect(send).toHaveBeenCalledTimes(allowed ? 1 : 0);
    expect(response.status).toBe(allowed ? 502 : 403);
  },
);

it.each([
  ["", true],
  [" ", false],
  ["{}", false],
] as const)("재검사 본문 %j", async (body, allowed) => {
  const send = vi.fn().mockRejectedValue(new Error("모의 연결 중단"));
  vi.stubGlobal("fetch", send);
  const request = new Request(
    source + "/api/v1/properties/p1/arrivals/A/readiness-checks",
    {
      method: "POST",
      headers: { Host: host, Origin: source, "Idempotency-Key": "test" },
      body,
    },
  );
  const response = await forwardOperator(request, compose, "mock");
  expect(send).toHaveBeenCalledTimes(allowed ? 1 : 0);
  expect(response.status).toBe(allowed ? 502 : 400);
});
