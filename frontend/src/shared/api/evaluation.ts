import createClient from "openapi-fetch";
import { z } from "zod";
import type { components, paths } from "./generated/stayready/openapi";
const metric = z.object({
  numerator: z.number(),
  denominator: z.number().nonnegative(),
  value: z.number().nullable(),
});
const report = z.object({
  runId: z.string(),
  sampleSize: z.int().nonnegative(),
  comparisons: z.array(
    z.object({
      method: z.enum(["full-review", "exception-review"]),
      exceptionFraction: z.number(),
      reviewSeconds: z.number(),
      metrics: z.object({
        "on-time-readiness": metric,
        "review-time-reduction": metric,
        "automatic-resolution": metric,
        "miss-rate": metric,
        "false-alarm-rate": metric,
      }),
    }),
  ),
  cases: z.array(
    z.object({
      kind: z.string(),
      reservationId: z.string(),
      problemId: z.string().nullable(),
      noticeId: z.string().nullable().optional(),
      occurredAt: z.string(),
      expected: z.string(),
      observed: z.string(),
    }),
  ),
}) satisfies z.ZodType<components["schemas"]["Report"]>;
export async function evaluation(
  runId: string,
  signal: AbortSignal,
  baseUrl = "",
  token?: string,
) {
  if (
    !runId ||
    /[\\/%]/.test(runId) ||
    Array.from(runId).some((c) => c.charCodeAt(0) < 32) ||
    [".", ".."].includes(runId)
  )
    return { status: 400 };
  try {
    const { response, data } = await createClient<paths>({ baseUrl }).GET(
      "/api/v1/evaluation-runs/{runId}",
      {
        params: { path: { runId } },
        signal,
        cache: "no-store",
        redirect: "error",
        headers: token ? { Authorization: "Bearer " + token } : {},
      },
    );
    if (!response.ok)
      return {
        status: [400, 401, 403, 404].includes(response.status)
          ? response.status
          : 502,
      };
    const parsed = report.safeParse(data);
    if (
      !parsed.success ||
      parsed.data.runId !== runId ||
      (token && JSON.stringify(parsed.data).includes(token))
    )
      return { status: 502 };
    return { status: 200, report: parsed.data };
  } catch {
    return { status: 502 };
  }
}
