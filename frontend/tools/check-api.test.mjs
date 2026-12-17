import assert from "node:assert/strict";
import test from "node:test";
import { checkApi } from "./check-api.mjs";

test("운영 화면의 지점 경로에만 요청하고 리다이렉트를 따라가지 않는다", async () => {
  let calls = 0;
  const failure = await checkApi(async (url, options) => {
    calls++;
    assert.equal(url, "http://127.0.0.1:3000/api/v1/properties");
    assert.equal(options.redirect, "manual");
    assert.ok(options.signal instanceof AbortSignal);
    return Response.json({
      items: [{ id: "p1", name: "서울", timeZone: "Asia/Seoul" }],
      nextCursor: null,
    });
  });
  assert.equal(calls, 1);
  assert.equal(failure, null);
});

for (const status of [302, 401, 403, 502, 503]) {
  test(`HTTP ${status} 오류 구분 및 원문 미노출`, async () => {
    const failure = await checkApi(async () => new Response("private", { status }));
    assert.match(failure, new RegExp(`HTTP ${status} `));
    assert.doesNotMatch(failure, /private/);
  });
}

test("화면 연결 실패와 백엔드 오류를 구분한다", async () => {
  const failure = await checkApi(async () => {
    throw new Error("private");
  });
  assert.match(failure, /운영 화면에 연결/);
  assert.doesNotMatch(failure, /private|502/);
});

test("HTTP 200이어도 지점 계약이 다른 응답을 거부한다", async () => {
  for (const data of ["<html>", '{"items":[]}', '{"items":[{}],"nextCursor":null}']) {
    assert.match(await checkApi(async () => new Response(data)), /형식 오류/);
  }
  assert.equal(
    await checkApi(async () => Response.json({ items: [], nextCursor: null })),
    null,
  );
});
