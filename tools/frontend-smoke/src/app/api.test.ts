// @vitest-environment node
import { expect, it } from "vitest";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import createClient from "openapi-fetch";
import { z } from "zod";
it("validates a mocked HTTP response", async () => {
  const server = setupServer(
    http.get("https://example.test/status", () =>
      HttpResponse.json({ ready: true }),
    ),
  );
  server.listen();
  try {
    const client = createClient<{
      "/status": {
        get: {
          responses: {
            200: { content: { "application/json": { ready: boolean } } };
          };
        };
      };
    }>({ baseUrl: "https://example.test" });
    const { data } = await client.GET("/status");
    expect(z.object({ ready: z.boolean() }).parse(data).ready).toBe(true);
  } finally {
    server.close();
  }
});
