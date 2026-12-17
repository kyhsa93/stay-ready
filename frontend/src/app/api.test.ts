import { expect, it } from "vitest";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import createClient from "openapi-fetch";
import { z } from "zod";
import type { StayReady } from "../shared/api";
it("U01 모의 지점 이름과 시간대를 검증한다", async () => {
  const baseUrl = "https://mock.invalid";
  const path = "/api/v1/properties";
  const response: StayReady.components["schemas"]["PropertyPage"] = {
    items: [
      { id: "p1", name: "가", timeZone: "Asia/Seoul" },
      { id: "p2", name: "나", timeZone: "Asia/Seoul" },
    ],
    nextCursor: null,
  };
  upstream.use(http.get(baseUrl + path, () => HttpResponse.json(response)));
  const { data } = await createClient<StayReady.paths>({ baseUrl }).GET(path);
  const schema = z.object({
    items: z.array(
      z.object({
        id: z.string().min(1),
        name: z.string().min(1),
        timeZone: z.string().min(1),
      }),
    ),
    nextCursor: z.string().nullable(),
  });
  expect(schema.parse(data)).toEqual(response);
});

import { GET, POST, PUT } from "./api/v1/properties/[[...path]]/route";
import { afterAll, beforeAll, vi } from "vitest";
import { operatorClient } from "@/shared/api";

const backend = "http://127.0.0.1:19823";
const origin = "http://localhost:3000";
const token = "mock-operator-283";
const root = "/api/v1/properties";
const upstream = setupServer();
beforeAll(() => {
  vi.stubEnv("STAYREADY_API_ORIGIN", backend);
  vi.stubEnv("STAYREADY_OPERATOR_TOKEN", token);
  upstream.listen();
});
afterAll(() => {
  upstream.close();
  vi.unstubAllEnvs();
});
it.each([403, 404, 409, 503])(
  "오류 %i의 서버 자격을 가린다",
  async (status) => {
    upstream.use(
      http.get(backend + root, () =>
        HttpResponse.json({ code: "error-code", message: token }, { status }),
      ),
    );
    const response = await GET(new Request(origin + root));
    expect(response.status).toBe(status);
    expect(await response.text()).not.toContain(token);
  },
);
it("통신 실패와 잘못된 응답을 구별한다", async () => {
  for (const [response, code] of [
    [HttpResponse.error(), "network-error"],
    [HttpResponse.json({ items: [] }), "invalid-response"],
  ] as const) {
    upstream.use(http.get(backend + root, () => response));
    expect((await (await GET(new Request(origin + root))).json()).code).toBe(
      code,
    );
  }
});
it("타입 클라이언트의 U01에서 서버 자격만 사용한다", async () => {
  let auth = "";
  const payload = {
    items: [{ id: "p1", name: "가", timeZone: "Asia/Seoul" }],
    nextCursor: null,
  };
  upstream.use(
    http.get(backend + root, ({ request }) => {
      auth = request.headers.get("authorization") ?? "";
      return HttpResponse.json(payload);
    }),
  );
  const { data } = await operatorClient.GET("/api/v1/properties", {
    baseUrl: origin,
    fetch: GET,
  });
  expect(data).toEqual(payload);
  expect(auth).toBe("Bearer " + token);
});
it("잘못된 필터와 다른 출처의 쓰기를 거부한다", async () => {
  expect(
    (await GET(new Request(origin + root + "/p1/arrivals?priority=bad")))
      .status,
  ).toBe(400);
  expect(
    (
      await PUT(
        new Request(
          origin + root + "/p1/room-changes/c1/proposals/p1/approval",
          { method: "PUT", headers: { origin: "https://mock.invalid" } },
        ),
      )
    ).status,
  ).toBe(403);
});
it("재검사 키와 수신된 Location을 확인한다", async () => {
  const path = root + "/p1/arrivals/A/readiness-checks";
  const location = root + "/p1/reservations/A/readiness-checks/K";
  for (const target of [location, "https://mock.invalid"]) {
    let key = "";
    upstream.use(
      http.post(backend + path, ({ request }) => {
        key = request.headers.get("Idempotency-Key") ?? "";
        return HttpResponse.json(
          { id: "K", status: "pending", requestedAt: "2026-12-16T10:00:00Z" },
          { status: 201, headers: { Location: target } },
        );
      }),
    );
    const response = await POST(
      new Request(origin + path, {
        method: "POST",
        headers: { origin, "Idempotency-Key": "abc" },
      }),
    );
    expect(key).toBe("abc");
    expect(response.status).toBe(target === location ? 201 : 502);
    expect(response.headers.get("location")).toBe(
      target === location ? location : null,
    );
  }
});

it("Compose 서버 주소만 추가로 허용한다", async () => {
  const internal = "http://backend:8080";
  const page = { items: [], nextCursor: null };
  upstream.use(http.get(internal + root, () => HttpResponse.json(page)));
  try {
    vi.stubEnv("STAYREADY_API_ORIGIN", internal);
    expect(await (await GET(new Request(origin + root))).json()).toEqual(page);
    for (const url of ["http://backend:8081", "http://backend:8080@other"]) {
      vi.stubEnv("STAYREADY_API_ORIGIN", url);
      expect((await (await GET(new Request(origin + root))).json()).code).toBe(
        "configuration",
      );
    }
  } finally {
    vi.stubEnv("STAYREADY_API_ORIGIN", backend);
  }
});
