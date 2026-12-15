// @vitest-environment node
import { expect, it } from "vitest";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import createClient from "openapi-fetch";
import { z } from "zod";
const makeClient = () =>
  createClient<{
    "/status": {
      get: {
        responses: {
          200: { content: { "application/json": { ready: boolean } } };
          503: { content: { "application/json": { code: string } } };
        };
      };
    };
  }>({ baseUrl: "https://example.test" });

it("validates a mocked HTTP response", async () => {
  const server = setupServer(
    http.get("https://example.test/status", () =>
      HttpResponse.json({ ready: true }),
    ),
  );
  server.listen();
  try {
    const { data } = await makeClient().GET("/status");
    expect(z.object({ ready: z.boolean() }).parse(data).ready).toBe(true);
  } finally {
    server.close();
  }
});

it("keeps HTTP 503 errors out of successful results", async () => {
  const server = setupServer(
    http.get("https://example.test/status", () =>
      HttpResponse.json({ code: "UNAVAILABLE" }, { status: 503 }),
    ),
  );
  server.listen();
  try {
    const { data, error, response } = await makeClient().GET("/status");
    expect(response.status).toBe(503);
    expect(data).toBeUndefined();
    expect(error).toEqual({ code: "UNAVAILABLE" });
  } finally {
    server.close();
  }
});
