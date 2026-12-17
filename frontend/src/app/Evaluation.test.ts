import { afterEach, expect, it, vi } from "vitest";
import { GET } from "./api/v1/evaluation-runs/[runId]/route";
import { sample } from "../../ui/evaluation";
afterEach(() => {
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
});
it("운영자 환경에서 평가 자격 사용 금지", async () => {
  vi.stubEnv("STAYREADY_EVALUATOR_TOKEN", "mock-eval");
  vi.stubEnv("STAYREADY_OPERATOR_TOKEN", "mock-operator");
  const response = await GET(new Request("http://localhost"), {
    params: Promise.resolve({ runId: "run1" }),
  });
  expect(response.status).toBe(403);
});
it("평가 실행 식별자 검증 및 원문 격리", async () => {
  vi.stubEnv("STAYREADY_EVALUATOR_TOKEN", "mock-eval");
  vi.stubEnv("STAYREADY_OPERATOR_TOKEN", "");
  vi.stubEnv("STAYREADY_API_ORIGIN", "http://127.0.0.1:8192");
  const mock = vi.fn(async (request: Request) => {
    expect(request.headers.get("Authorization")).toBe("Bearer mock-eval");
    return Response.json(sample());
  });
  vi.stubGlobal("fetch", mock);
  for (const [runId, status] of [
    ["run1", 200],
    ["another", 502],
    ["..", 400],
  ] as const) {
    const response = await GET(new Request("http://localhost"), {
      params: Promise.resolve({ runId }),
    });
    expect(response.status).toBe(status);
    expect(await response.text()).not.toContain("mock-eval");
  }
  expect(mock).toHaveBeenCalledTimes(2);
});
