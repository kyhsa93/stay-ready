import { spawn } from "node:child_process";
import { createServer } from "node:http";
import { createRequire } from "node:module";
import { once } from "node:events";
import assert from "node:assert/strict";
const { chromium, expect } = createRequire(
  new URL("../frontend/package.json", import.meta.url),
)("@playwright/test");
const host = "127.0.0.1",
  port = "3391",
  base = "http://" + host + ":" + port;
const calls = [];
const api = createServer((req, res) => {
  const url = new URL(req.url, base),
    ga = url.pathname.includes("/ga/"),
    second = url.searchParams.has("cursor");
  calls.push(req.url);
  const size = ga ? 200 : 1;
  const data = url.pathname.endsWith("/properties")
    ? {
        items: ["ga", "na"].map((id, i) => ({
          id,
          name: i ? "나" : "가",
          timeZone: "Asia/Seoul",
        })),
        nextCursor: null,
      }
    : url.pathname.endsWith("/readiness-summary")
      ? {
          localDate: "2026-12-16",
          asOf: "2026-12-16T15:30:00+09:00",
          total: size,
          ready: size - 1,
          notReady: 1,
          urgent: 1,
        }
      : {
          items: Array.from({ length: Math.min(100, size) }, (_, i) => {
            const n = i + (second ? 100 : 0);
            return {
              reservationId: (ga ? "A" : "B") + n,
              roomId: String(1203 + n),
              priority: n ? "normal" : "urgent",
              readiness: n ? "ready" : "not-ready",
              reasonCodes: [],
              checkInAt: "2026-12-16T16:00:00+09:00",
            };
          }),
          nextCursor: ga && !second ? "next" : null,
        };
  res.setHeader("Content-Type", "application/json");
  res.end(JSON.stringify(data));
});
api.listen(0, host);
await once(api, "listening");
const next = spawn(
  "node_modules/.bin/next",
  ["start", "--hostname", host, "--port", port],
  {
    env: {
      ...process.env,
      STAYREADY_API_ORIGIN: "http://" + host + ":" + api.address().port,
      STAYREADY_OPERATOR_TOKEN: "virtual",
    },
  },
);
next.stderr.pipe(process.stderr);
let browser;
try {
  await new Promise((resolve, reject) => {
    next.stdout.on("data", (s) => {
      if (/ready/i.test(s)) resolve();
    });
    next.once("exit", () => reject(Error("서버 시작 실패")));
  });
  browser = await chromium.launch({ channel: "chrome" });
  const page = await browser.newPage();
  const link = (name) => page.getByRole("link", { name });
  let start = performance.now();
  const observed = {};
  function measure(stage) {
    observed[stage] = calls.slice().sort();
    console.log(
      stage,
      Math.round(performance.now() - start),
      calls.splice(0).length,
    );
    start = performance.now();
  }
  await page.goto(base);
  await link(/지점 가/).waitFor();
  measure("홈");
  await link(/지점 가/).click();
  await expect(page.getByRole("listitem")).toHaveCount(100);
  measure("가 100");
  await page.getByText("더 보기").click();
  await expect(page.getByRole("listitem")).toHaveCount(200);
  measure("가 200");
  await page.waitForTimeout(11000);
  measure("가 폴링");
  await link(/지점 선택/).click();
  await link(/지점 나/).waitFor();
  measure("복귀");
  await link(/지점 나/).click();
  await page.getByText("예약 B0", { exact: true }).waitFor();
  measure("나 1");
  await page.waitForTimeout(11000);
  measure("나 폴링");
  await browser.close();
  if (!process.argv.includes("--requests"))
    for (const path of ["/", "/properties/ga/arrivals"]) {
      const child = spawn(
        "node_modules/.bin/lighthouse",
        [
          base + path,
          "--chrome-flags=--headless",
          "--only-categories=performance,accessibility",
          "--quiet",
          "--output=json",
        ],
        { stdio: ["ignore", "pipe", "inherit"] },
      );
      let raw = "";
      child.stdout.on("data", (s) => (raw += s));
      const [status] = await once(child, "close");
      assert.equal(status, 0);
      const { categories, audits } = JSON.parse(raw);
      console.log(
        path,
        categories.performance.score,
        categories.accessibility.score,
        audits["largest-contentful-paint"].numericValue,
        calls.splice(0).length,
      );
    }
  const root = "/api/v1/properties";
  const first = (id) => [
    root + "/" + id + "/readiness-summary",
    root + "/" + id + "/arrivals?limit=100",
  ];
  const cursor = root + "/ga/arrivals?cursor=next&limit=100";
  const ga = [...first("ga"), cursor];
  assert.deepEqual(observed, {
    홈: [root],
    "가 100": [root, ...first("ga")].sort(),
    "가 200": [cursor],
    "가 폴링": ga.concat(ga).sort(),
    복귀: [root],
    "나 1": [root, ...first("na")].sort(),
    "나 폴링": first("na").concat(first("na")).sort(),
  });
} finally {
  await browser?.close();
  next.kill();
  api.close();
}
