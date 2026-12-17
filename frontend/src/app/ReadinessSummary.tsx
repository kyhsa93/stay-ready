"use client";
import Link from "next/link";
import { useEffect } from "react";
import {
  useOperatorQuery,
  invalidateProperty,
  type StayReady,
} from "@/shared/api";
import { QueryState } from "@/shared/ui";
import styles from "./summary.module.css";

type Summary = StayReady.components["schemas"]["Summary"];

export function SummaryView({
  summary,
  propertyId,
  timeZone,
}: {
  summary: Summary;
  propertyId: string;
  timeZone: string;
}) {
  const time = new Intl.DateTimeFormat("ko-KR", {
    timeZone,
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  }).format(new Date(summary.asOf));
  return (
    <section aria-label="입실 준비 현황" className={styles.panel}>
      <div className={styles.header}>
        <h2>입실 준비 현황</h2>
        <span>
          <time dateTime={summary.localDate}>{summary.localDate}</time> ·{" "}
          <time dateTime={summary.asOf}>{time}</time> 현지 기준
        </span>
      </div>
      <div className={styles.metrics}>
        {(
          [
            ["전체", summary.total],
            ["준비 완료", summary.ready],
            ["미준비", summary.notReady],
          ] as const
        ).map(([label, value]) => (
          <div key={label}>
            {label} <strong>{value}건</strong>
          </div>
        ))}
        <Link
          prefetch={false}
          href={
            "/properties/" +
            encodeURIComponent(propertyId) +
            "/arrivals?priority=urgent"
          }
        >
          긴급 <strong>{summary.urgent}건</strong>
          <span aria-hidden="true">→</span>
        </Link>
      </div>
    </section>
  );
}

export function ReadinessSummary({
  propertyId,
  timeZone,
  session,
}: {
  propertyId: string;
  timeZone: string;
  session: string;
}) {
  const { state, refresh } = useOperatorQuery({
    session,
    operation: "U02",
    params: { path: { propertyId } },
  });
  useEffect(() => {
    const format = new Intl.DateTimeFormat("en-CA", {
      timeZone,
      year: "numeric",
      month: "numeric",
      day: "numeric",
    });
    let day = format.format(new Date());
    let timer: number;
    function tick() {
      const now = new Date();
      const current = format.format(now);
      if (day !== current) {
        day = current;
        invalidateProperty(session, propertyId);
      }
      window.clearTimeout(timer);
      timer = window.setTimeout(tick, 60000 - (now.getTime() % 60000));
    }
    tick();
    document.addEventListener("visibilitychange", tick);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", tick);
    };
  }, [timeZone, session, propertyId]);
  if (state.status === "loading") return <QueryState state="loading" />;
  if (state.status !== "success")
    return <QueryState state="failed" onRetry={refresh} />;
  return (
    <SummaryView
      summary={state.data}
      propertyId={propertyId}
      timeZone={timeZone}
    />
  );
}
