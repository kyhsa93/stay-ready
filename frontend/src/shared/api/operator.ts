import createClient from "openapi-fetch";
import { z } from "zod";
import type { components, paths } from "./generated/stayready/openapi";

const id = z.string().min(1);
const time = z.iso.datetime({ offset: true });
const count = z.int().nonnegative();
const priority = z.enum(["normal", "watch", "urgent"]);
const readiness = z.enum(["ready", "not-ready"]);
const condition = z.object({
  status: z.enum(["met", "unmet", "unknown"]),
  reasonCode: id.nullable(),
  lastConfirmedAt: time.nullable(),
});
const conditions = z.object({
  reservation: condition,
  assignment: condition,
  housekeeping: condition,
  access: condition,
  notice: condition,
});
const arrival = z.object({
  reservationId: id,
  checkInAt: time,
  roomId: id.nullable(),
  readiness,
  priority,
  reasonCodes: z.array(id),
});
const check = { id, requestedAt: time };
const page = <T extends z.ZodType>(item: T) =>
  z.object({ items: z.array(item), nextCursor: id.nullable() });
const schemas = {
  PropertyPage: page(z.object({ id, name: id, timeZone: id })),
  NotificationFeed: z.object({
    items: z
      .array(
        z.object({
          eventId: id,
          producer: z.enum(["pms", "housekeeping", "access", "messaging"]),
          eventType: z.enum([
            "ReservationChanged",
            "ReservationCancelled",
            "AssignmentChanged",
            "RoomConditionChanged",
            "AccessGrantPrepared",
            "AccessGrantRevoked",
            "GuestNoticeDispatched",
          ]),
          receivedAt: time,
          reservationId: id.nullable(),
          roomId: id.nullable(),
          cleaned: z.boolean().nullable(),
          inspected: z.boolean().nullable(),
          outOfService: z.boolean().nullable(),
        }),
      )
      .max(30),
  }),
  Summary: z.object({
    localDate: z.iso.date(),
    asOf: time,
    total: count,
    ready: count,
    notReady: count,
    urgent: count,
  }),
  ArrivalPage: page(arrival),
  Detail: arrival.extend({
    reservationVersion: count,
    lastCheckedAt: time.nullable(),
    conditions,
    recommendedAction: id.nullable(),
    activeRoomChangeId: id.nullable(),
  }),
  HistoryPage: page(
    z.object({
      occurredAt: time,
      kind: id,
      result: id,
      reason: id.nullable(),
      operationKey: id.nullable(),
      roomChangeId: id.nullable(),
    }),
  ),
  Change: z.object({
    reservationId: id,
    stage: z.enum([
      "review",
      "awaiting-confirmations",
      "preparing-access",
      "dispatching-notice",
      "rechecking",
      "completed",
      "blocked",
      "cancelled",
    ]),
    blockedReason: id.nullable(),
    proposals: z.array(
      z.object({
        id,
        roomId: id,
        roomLabel: id,
        expectedReservationVersion: count,
        status: z.enum(["pending", "approved", "invalidated", "superseded"]),
      }),
    ),
    operations: z.array(
      z.object({
        kind: id,
        status: z.enum([
          "scheduled",
          "in-flight",
          "unknown",
          "succeeded",
          "transient-failure",
          "permanent-failure",
          "cancelled",
        ]),
        lastUpdatedAt: time,
      }),
    ),
  }),
  Check: z.union([
    z.object({ ...check, status: z.literal("pending") }),
    z.object({ ...check, status: z.literal("failed"), reasonCode: id }),
    z.object({
      ...check,
      status: z.literal("superseded"),
      supersededByCheckId: id,
    }),
    z.object({
      ...check,
      status: z.literal("completed"),
      checkedAt: time,
      readiness,
      conditions,
    }),
    z.object({
      ...check,
      status: z.literal("completed"),
      checkedAt: time,
      readiness: z.literal("excluded"),
    }),
  ]),
  Approval: z.object({
    changeId: id,
    proposalId: id,
    roomId: id,
    expectedReservationVersion: count,
    approvedAt: time,
    changeHref: id,
  }),
  Error: z.object({ code: id, message: id, changeId: id.optional() }),
} satisfies {
  [K in keyof components["schemas"]]?: z.ZodType<components["schemas"][K]>;
};

const base = "/api/v1/properties";
const routes = [
  ["GET", base, "PropertyPage"],
  ["GET", "/api/v1/properties/{propertyId}/notifications", "NotificationFeed"],
  ["GET", "/api/v1/properties/{propertyId}/readiness-summary", "Summary"],
  ["GET", "/api/v1/properties/{propertyId}/arrivals", "ArrivalPage"],
  ["GET", "/api/v1/properties/{propertyId}/arrivals/{reservationId}", "Detail"],
  [
    "GET",
    "/api/v1/properties/{propertyId}/reservations/{reservationId}/history",
    "HistoryPage",
  ],
  ["GET", "/api/v1/properties/{propertyId}/room-changes/{changeId}", "Change"],
  [
    "POST",
    "/api/v1/properties/{propertyId}/arrivals/{reservationId}/readiness-checks",
    "Check",
  ],
  [
    "GET",
    "/api/v1/properties/{propertyId}/reservations/{reservationId}/readiness-checks/{checkId}",
    "Check",
  ],
  [
    "PUT",
    "/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval",
    "Approval",
  ],
  [
    "GET",
    "/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval",
    "Approval",
  ],
] as const satisfies readonly [string, keyof paths, keyof typeof schemas][];
type OperatorPaths = Pick<paths, (typeof routes)[number][1]>;
export const operatorClient = createClient<OperatorPaths>({
  cache: "no-store",
  redirect: "error",
});

const paging = {
  limit: z
    .string()
    .regex(/^(?:[1-9]\d?|100)$/)
    .optional(),
  cursor: id.optional(),
};
const filters = z.strictObject({
  ...paging,
  priority: priority.optional(),
  readiness: readiness.optional(),
});
const headers = { "Cache-Control": "no-store" };
function failure(status: number, code: string) {
  return Response.json(
    { code, message: "요청을 처리하지 못했습니다." },
    { status, headers },
  );
}
const invalid = () => failure(502, "invalid-response");

function sameOperatorOrigin(request: Request, backend: string) {
  const source = request.headers.get("origin");
  if (backend !== "http://backend:8080")
    return source === new URL(request.url).origin;
  const host = request.headers.get("host");
  return (
    !!host &&
    /^(127\.0\.0\.1|localhost)(:[1-9]\d{0,4})?$/.test(host) &&
    source === "http://" + host &&
    URL.canParse(source)
  );
}

async function emptyBody(request: Request) {
  if (!request.body) return true;
  try {
    const reader = request.body.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) return true;
        if (value.byteLength) {
          void reader.cancel().catch(() => {});
          return false;
        }
      }
    } finally {
      reader.releaseLock();
    }
  } catch {
    return false;
  }
}

export async function forwardOperator(
  request: Request,
  origin: string,
  token: string,
) {
  const { pathname, searchParams, search } = new URL(request.url);
  const { method } = request;
  const route = routes.find(
    ([verb, path]) =>
      verb === method &&
      new RegExp("^" + path.replace(/\{\w+\}/g, "[^/]+") + "$").test(pathname),
  );
  if (!route) return failure(404, "resource-not-found");
  const kind = route[2];
  const query =
    kind === "ArrivalPage"
      ? filters
      : kind === "HistoryPage" || kind === "PropertyPage"
        ? z.strictObject(paging)
        : z.strictObject({});
  if (
    !query.safeParse(Object.fromEntries(searchParams)).success ||
    searchParams.size !== new Set(searchParams.keys()).size
  )
    return failure(400, "invalid-query");
  const segments = pathname.split("/");
  let parts: string[];
  try {
    parts = segments.map(decodeURIComponent);
  } catch {
    return failure(400, "invalid-path");
  }
  if (
    parts.some(
      (value) =>
        value.includes("/") ||
        value.includes("\\") ||
        Array.from(value).some((c) => c.charCodeAt(0) < 32) ||
        value === "." ||
        value === "..",
    )
  )
    return failure(400, "invalid-path");
  if (
    (origin !== "http://backend:8080" &&
      !/^http:\/\/127\.0\.0\.1:\d+$/.test(origin)) ||
    !token
  )
    return failure(502, "configuration");
  const outgoing = new Headers({ Authorization: "Bearer " + token });
  let version: number | undefined;
  if (method !== "GET" && !sameOperatorOrigin(request, origin))
    return failure(403, "invalid-origin");
  if (method === "PUT") {
    const parsed = z
      .strictObject({ expectedReservationVersion: count })
      .safeParse(await request.json().catch(() => null));
    if (!parsed.success) return failure(400, "invalid-decision");
    version = parsed.data.expectedReservationVersion;
    outgoing.set("Content-Type", "application/json");
  } else if (method === "POST") {
    const key = request.headers.get("Idempotency-Key");
    if (!key || !(await emptyBody(request)))
      return failure(400, "invalid-check");
    outgoing.set("Idempotency-Key", key);
  }
  let response: Response;
  try {
    response = await fetch(origin + pathname + search, {
      method,
      headers: outgoing,
      cache: "no-store",
      redirect: "error",
      signal: request.signal,
      body:
        version === undefined
          ? undefined
          : JSON.stringify({ expectedReservationVersion: version }),
    });
  } catch {
    return failure(502, "network-error");
  }
  const raw: unknown = await response.json().catch(() => null);
  if (!response.ok) {
    const result = schemas.Error.safeParse(raw);
    if (
      !result.success ||
      ![400, 401, 403, 404, 409, 503].includes(response.status)
    )
      return invalid();
    return failure(
      response.status,
      result.data.code.includes(token) ? "upstream-error" : result.data.code,
    );
  }
  if (response.status !== 200 && (method === "GET" || response.status !== 201))
    return invalid();
  const parsed = schemas[kind].safeParse(raw);
  if (!parsed.success) return invalid();
  const data = parsed.data;
  if (
    "reservationId" in data &&
    kind === "Detail" &&
    data.reservationId !== parts[6]
  )
    return invalid();
  if (
    "changeHref" in data &&
    (data.changeId !== parts[6] ||
      data.proposalId !== parts[8] ||
      data.changeHref !== segments.slice(0, 7).join("/") ||
      (version !== undefined && version !== data.expectedReservationVersion))
  )
    return invalid();
  if ("requestedAt" in data && method === "GET" && data.id !== parts[8])
    return invalid();
  const resultHeaders = new Headers(headers);
  if (method !== "GET") {
    const location = response.headers.get("Location");
    const expected =
      "requestedAt" in data
        ? base +
          "/" +
          segments[4] +
          "/reservations/" +
          segments[6] +
          "/readiness-checks/" +
          encodeURIComponent(data.id)
        : pathname;
    if (location !== expected) return invalid();
    resultHeaders.set("Location", location);
  }
  return Response.json(data, {
    status: response.status,
    headers: resultHeaders,
  });
}
