"use client";

import { useCallback, useSyncExternalStore } from "react";
import type { operations } from "./generated/stayready/openapi";
import { operatorClient } from "./operator";

type Read =
  "U01" | "U02" | "U03" | "U04" | "U05" | "U06" | "U08" | "U10" | "U12";
type Query = {
  [K in Read]: {
    session: string;
    accessScope?: "home" | "property";
    completedChangeId?: string;
    operation: K;
    params: operations[K]["parameters"];
  };
}[Read];
type Data<K extends Read> =
  operations[K]["responses"][200]["content"]["application/json"];

function read(query: Query, signal: AbortSignal) {
  switch (query.operation) {
    case "U01":
      return operatorClient.GET("/api/v1/properties", {
        params: query.params,
        signal,
      });
    case "U12":
      return operatorClient.GET(
        "/api/v1/properties/{propertyId}/notifications",
        { params: query.params, signal },
      );
    case "U02":
      return operatorClient.GET(
        "/api/v1/properties/{propertyId}/readiness-summary",
        { params: query.params, signal },
      );
    case "U03":
      return operatorClient.GET("/api/v1/properties/{propertyId}/arrivals", {
        params: query.params,
        signal,
      });
    case "U04":
      return operatorClient.GET(
        "/api/v1/properties/{propertyId}/arrivals/{reservationId}",
        { params: query.params, signal },
      );
    case "U05":
      return operatorClient.GET(
        "/api/v1/properties/{propertyId}/reservations/{reservationId}/history",
        { params: query.params, signal },
      );
    case "U06":
      return operatorClient.GET(
        "/api/v1/properties/{propertyId}/room-changes/{changeId}",
        { params: query.params, signal },
      );
    case "U08":
      return operatorClient.GET(
        "/api/v1/properties/{propertyId}/reservations/{reservationId}/readiness-checks/{checkId}",
        { params: query.params, signal },
      );
    case "U10":
      return operatorClient.GET(
        "/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval",
        { params: query.params, signal },
      );
  }
}

type State<T> =
  | { status: "loading" | "timeout" }
  | { status: "error"; code: string; httpStatus: number; previous?: T }
  | { status: "success"; data: T };
const initial = { status: "loading" } as const;
const idle = () => initial;

function createEntry(query: Query) {
  const listeners = new Set<() => void>();
  let state: State<Data<Read>> = initial;
  let controller: AbortController | undefined;
  let timer: number | undefined;
  let deadline: number | undefined;
  function update(next: State<Data<Read>>) {
    state = next;
    listeners.forEach((listener) => listener());
  }
  const periodic = ["U02", "U03", "U04", "U05", "U12"].includes(
    query.operation,
  );
  const job = query.operation === "U06" || query.operation === "U08";
  let online = navigator.onLine;
  let paused = document.hidden || !online;
  let running = false;
  let expires = 0;
  function pause() {
    controller?.abort();
    window.clearTimeout(timer);
  }
  function stop() {
    running = false;
    pause();
    window.clearTimeout(deadline);
  }
  function timeout() {
    stop();
    update({ status: "timeout" });
  }
  function activity(event: Event) {
    if (event.type === "offline") online = false;
    if (event.type === "online") online = true;
    const inactive = document.hidden || !online;
    if (paused === inactive) return;
    paused = inactive;
    if (paused) pause();
    else if (running) void load();
  }
  window.addEventListener("online", activity);
  window.addEventListener("offline", activity);
  document.addEventListener("visibilitychange", activity);
  function dispose() {
    stop();
    window.removeEventListener("online", activity);
    window.removeEventListener("offline", activity);
    document.removeEventListener("visibilitychange", activity);
  }
  function schedule(retry: boolean) {
    if (periodic && retry) timer = window.setTimeout(load, 5000);
    else {
      running = false;
      window.clearTimeout(deadline);
    }
  }
  function failure(httpStatus: number, code: string) {
    if (query.operation === "U04" && httpStatus === 404) {
      const { propertyId, reservationId } = query.params.path;
      invalidateProperty(query.session, propertyId, reservationId, false);
    }
    const transient = httpStatus === 0 || httpStatus >= 500;
    schedule(transient);
    const previous =
      query.operation === "U04" && transient
        ? state.status === "success"
          ? state.data
          : state.status === "error"
            ? state.previous
            : undefined
        : undefined;
    update({ status: "error", httpStatus, code, previous });
  }
  async function load() {
    if (paused || !running) return;
    if (job && Date.now() >= expires) return timeout();

    const request = new AbortController();
    controller = request;
    try {
      const { data, error, response } = await read(query, request.signal);
      if (request.signal.aborted) return;
      if (job && Date.now() >= expires) return timeout();
      if (!data) {
        failure(response.status, error.code);
        return;
      }
      const polling =
        ("status" in data && data.status === "pending") ||
        ("stage" in data &&
          [
            "awaiting-confirmations",
            "preparing-access",
            "dispatching-notice",
            "rechecking",
          ].includes(data.stage));
      if (job && polling) timer = window.setTimeout(load, 2000);
      else schedule(true);
      update({ status: "success", data });
    } catch {
      if (request.signal.aborted) return;
      failure(0, "network-error");
    }
  }
  function refresh() {
    stop();
    update(initial);
    running = true;
    if (job) {
      expires = Date.now() + 60000;
      deadline = window.setTimeout(timeout, 60000);
    }
    void load();
  }
  return { query, listeners, refresh, dispose, snapshot: () => state };
}

const active = new Map<string, ReturnType<typeof createEntry>>();
function subscribe(key: string, listener: () => void) {
  let entry = active.get(key);
  if (!entry) {
    entry = createEntry(JSON.parse(key));
    active.set(key, entry);
    entry.refresh();
  }
  entry.listeners.add(listener);
  return () => {
    entry.listeners.delete(listener);
    if (!entry.listeners.size) {
      entry.dispose();
      if (active.get(key) === entry) active.delete(key);
    }
  };
}

export function clearSession(session: string) {
  for (const [key, entry] of active) {
    if (entry.query.session !== session) continue;
    entry.dispose();
    active.delete(key);
    for (const listener of entry.listeners) listener();
  }
}

export function invalidateProperty(
  session: string,
  propertyId: string,
  reservationId?: string,
  includeDetail = true,
) {
  for (const entry of [...active.values()]) {
    const { query } = entry;
    if (!["U02", "U03", "U04", "U05"].includes(query.operation)) continue;
    if (!includeDetail && query.operation === "U04") continue;
    const path = query.params.path;
    if (query.session !== session || path?.propertyId !== propertyId) continue;
    if (
      reservationId &&
      "reservationId" in path &&
      path.reservationId !== reservationId
    )
      continue;
    entry.refresh();
  }
}

export function useOperatorQuery<Q extends Query>(query: Q) {
  const key = JSON.stringify(query, (_, value) =>
    value && typeof value === "object"
      ? Object.fromEntries(
          Object.entries(value).sort(([a], [b]) => a.localeCompare(b)),
        )
      : value,
  );
  const state = useSyncExternalStore(
    useCallback((listener: () => void) => subscribe(key, listener), [key]),
    () => active.get(key)?.snapshot() ?? initial,
    idle,
  ) as State<Data<Q["operation"]>>;
  const refresh = useCallback(() => active.get(key)?.refresh(), [key]);
  return { state, refresh };
}
