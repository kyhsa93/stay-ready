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
  const server = setupServer(
    http.get(baseUrl + path, () => HttpResponse.json(response)),
  );
  server.listen();
  try {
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
  } finally {
    server.close();
  }
});
