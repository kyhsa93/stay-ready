"use client";
import { useState, type ReactNode } from "react";
import { reasons } from "./reasons";
import { ReservationDetail } from "./ReservationDetail";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useOperatorQuery, type StayReady } from "@/shared/api";
import { Badge, Button, QueryState } from "@/shared/ui";
import styles from "./arrivals.module.css";

type Arrival = StayReady.components["schemas"]["Arrival"];
type Filters = Partial<Pick<Arrival, "priority" | "readiness">>;
const priorityLabels = { normal: "일반 대기", watch: "주의", urgent: "긴급" };
const readinessLabels = { ready: "준비 완료", "not-ready": "미준비" };
const clock = new Intl.DateTimeFormat("ko-KR", {
  timeZone: "Asia/Seoul",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});
export function filtersFrom(params: Pick<URLSearchParams, "get">): Filters {
  const priority = params.get("priority");
  const readiness = params.get("readiness");
  return {
    ...(priority === "normal" || priority === "watch" || priority === "urgent"
      ? { priority }
      : {}),
    ...(readiness === "ready" || readiness === "not-ready"
      ? { readiness }
      : {}),
  };
}
function base(id: string) {
  return "/properties/" + encodeURIComponent(id) + "/arrivals";
}
function suffix(filters: Filters) {
  const params = new URLSearchParams(filters);
  return params.size ? "?" + params : "";
}
export function DetailEntry({
  property,
  propertyId,
  changeId,
  reservationId,
}: {
  propertyId: string;
  changeId?: string;
  reservationId: string;
  property: StayReady.components["schemas"]["Property"];
}) {
  const filters = filtersFrom(useSearchParams());
  return (
    <>
      <Link
        prefetch={false}
        href={
          base(propertyId) +
          (changeId ? "/" + encodeURIComponent(reservationId) : "") +
          suffix(filters)
        }
      >
        {changeId ? "← 예약 상세" : "← 입실 목록"}
      </Link>
      <div className="date">
        지점 {property.name} · {property.timeZone}
      </div>
      <h1>{changeId ? "객실 변경" : "예약 상세"}</h1>
      <ReservationDetail
        search={suffix(filters)}
        propertyId={propertyId}
        reservationId={reservationId}
        changeId={changeId}
        timeZone={property.timeZone}
      />
    </>
  );
}

export function ArrivalRows({
  rows,
  propertyId,
  filters,
}: {
  rows: Arrival[];
  propertyId: string;
  filters: Filters;
}) {
  return (
    <ul>
      {rows.map((row) => (
        <li key={row.reservationId} className={styles.row}>
          <time dateTime={row.checkInAt}>
            {clock.format(new Date(row.checkInAt))}
          </time>
          <strong>{row.roomId ? row.roomId + "호" : "객실 미배정"}</strong>
          <span>예약 {row.reservationId}</span>
          <Badge tone={row.priority}>{priorityLabels[row.priority]}</Badge>
          <span className={styles.readiness}>
            {readinessLabels[row.readiness]}
          </span>
          <Link
            prefetch={false}
            href={
              base(propertyId) +
              "/" +
              encodeURIComponent(row.reservationId) +
              suffix(filters)
            }
            aria-label={"예약 " + row.reservationId + " 상세 보기"}
          >
            상세 보기
          </Link>
          {row.reasonCodes.length > 0 && (
            <small>
              {row.reasonCodes
                .map((code) => reasons.get(code) ?? "사유 확인 필요")
                .join(" · ")}
            </small>
          )}
        </li>
      ))}
    </ul>
  );
}
type Props = { propertyId: string; forbidden: ReactNode };
function Results({
  propertyId,
  filters,
  forbidden,
  cursors = [],
  clear,
}: { filters: Filters; cursors?: string[]; clear: () => void } & Props) {
  const [more, setMore] = useState(false);
  const cursor = cursors.at(-1);
  const { state, refresh } = useOperatorQuery({
    session: "operator",
    operation: "U03",
    params: {
      path: { propertyId },
      query: { ...filters, limit: 100, ...(cursor ? { cursor } : {}) },
    },
  });
  if (state.status === "loading") return <QueryState state="loading" />;
  if (state.status === "error" && state.httpStatus === 403) return forbidden;
  if (state.status !== "success")
    return <QueryState state="failed" onRetry={refresh} />;
  const { items, nextCursor } = state.data;
  if (nextCursor && cursors.includes(nextCursor))
    return <QueryState state="failed" onRetry={refresh} />;
  if (!items.length && !nextCursor && !cursor)
    return <QueryState state="empty" onClear={clear} />;
  return (
    <>
      <ArrivalRows rows={items} propertyId={propertyId} filters={filters} />
      {nextCursor &&
        (more ? (
          <Results
            key={nextCursor}
            propertyId={propertyId}
            forbidden={forbidden}
            filters={filters}
            clear={clear}
            cursors={[...cursors, nextCursor]}
          />
        ) : (
          <Button variant="secondary" onClick={() => setMore(true)}>
            더 보기
          </Button>
        ))}
    </>
  );
}

export function ArrivalList({ propertyId, forbidden }: Props) {
  const filters = filtersFrom(useSearchParams());
  function change(field?: keyof Filters, value?: string) {
    const next = { ...filters };
    if (field && value) Object.assign(next, { [field]: value });
    else if (field) delete next[field];
    window.history.pushState(
      null,
      "",
      base(propertyId) + (field ? suffix(next) : ""),
    );
  }
  return (
    <>
      <div className={styles.filters}>
        <label>
          우선순위
          <select
            value={filters.priority ?? ""}
            onChange={(e) => change("priority", e.target.value)}
          >
            <option value="">전체</option>
            {Object.entries(priorityLabels).map(([v, t]) => (
              <option value={v} key={v}>
                {t}
              </option>
            ))}
          </select>
        </label>
        <label>
          준비 여부
          <select
            value={filters.readiness ?? ""}
            onChange={(e) => change("readiness", e.target.value)}
          >
            <option value="">전체</option>
            {Object.entries(readinessLabels).map(([v, t]) => (
              <option value={v} key={v}>
                {t}
              </option>
            ))}
          </select>
        </label>
      </div>
      <Results
        key={suffix(filters)}
        propertyId={propertyId}
        filters={filters}
        forbidden={forbidden}
        clear={() => change()}
      />
    </>
  );
}
