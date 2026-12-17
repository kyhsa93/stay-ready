import { evaluation } from "@/shared/api";
export async function GET(
  request: Request,
  context: { params: Promise<{ runId: string }> },
) {
  const token = process.env.STAYREADY_EVALUATOR_TOKEN;
  const origin = process.env.STAYREADY_API_ORIGIN ?? "";
  const headers = { "Cache-Control": "private, no-store" };
  if (!token || process.env.STAYREADY_OPERATOR_TOKEN)
    return Response.json({}, { status: 403, headers });
  if (
    origin !== "http://backend:8080" &&
    !/^http:\/\/127\.0\.0\.1:\d+$/.test(origin)
  )
    return Response.json({}, { status: 502, headers });
  const { runId } = await context.params;
  const result = await evaluation(runId, request.signal, origin, token);
  return Response.json(result.report ?? {}, { status: result.status, headers });
}
