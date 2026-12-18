"use client";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { type StayReady, useOperatorQuery } from "@/shared/api";
import { Button, Badge } from "@/shared/ui";
import { reasonLabel, reasonList } from "./reasons";
import { eventTitle, eventRoom } from "./eventLabels";
import styles from "./history.module.css";
type Row = StayReady.components["schemas"]["History"];
type Props = { propertyId: string; reservationId: string; timeZone: string };
const kinds = new Map(
  Object.entries({
    "room-change": "객실 변경",
    "room-proposal": "대체 객실",
    reservation: "예약",
    "assignment-change": "배정",
    "access-revocation": "회수",
    "access-grant": "발급",
    "guest-notice": "안내",
    "housekeeping-alert": "정비 담당자 알림",
    recheck: "수동 재검사",
    fault: "고장",
  }),
);
const labels = new Map(
  Object.entries({
    review: "검토 중",
    pending: "추천",
    approved: "승인",
    invalidated: "무효",
    superseded: "대체됨",
    failed: "실패",
    received: "수신",
    scheduled: "예정",
    "in-flight": "진행 중",
    unknown: "미확인",
    succeeded: "성공",
    "transient-failure": "일시 실패",
    "permanent-failure": "실패",
    blocked: "보류",
    cancelled: "취소",
    ready: "준비 완료",
    "not-ready": "미준비",
    completed: "완료",
    rechecking: "재검증 중",
    "awaiting-confirmations": "배정·회수 확인 중",
    "preparing-access": "권한 준비 중",
    "dispatching-notice": "안내 발송 중",
  }),
);
function historyReason(kind: string, result: string, reason: string) {
  if (kind === "room-proposal") {
    if (result === "pending" || result === "approved") return reason;
    if (result === "invalidated" && reason.includes(" ")) {
      const [id, code] = reason.split(" ");
      return id + " " + reasonLabel(code);
    }
  }
  return (
    labels.get(reason) ??
    (/^[가-힣0-9 ]+$/.test(reason)
      ? reason
      : reasonList(reason.split(",").map((code) => code.trim())))
  );
}

export function Timeline({
  items,
  timeZone,
}: {
  items: Row[];
  timeZone: string;
}) {
  const clock = new Intl.DateTimeFormat("ko-KR", {
    timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hourCycle: "h23",
  });
  return (
    <ol className={styles.rows}>
      {items.map(({ kind, result, reason, occurredAt, event }, i) => {
        const name = event
          ? eventTitle(event)
          : kind === "recheck" && result === "failed"
            ? "검사"
            : (kinds.get(kind) ?? kind);
        const detail = event
          ? eventRoom(event)
          : reason && historyReason(kind, result, reason);
        const tone =
          result === "failed" || result.endsWith("failure")
            ? "urgent"
            : ["blocked", "unknown"].includes(result)
              ? "watch"
              : ["succeeded", "ready", "completed"].includes(result)
                ? "ready"
                : "normal";
        return (
          <li key={i}>
            <time dateTime={occurredAt}>
              {clock.format(new Date(occurredAt))}
            </time>
            <strong>{name}</strong>
            <Badge tone={tone}>{labels.get(result) ?? result}</Badge>
            {detail && <small>{detail}</small>}
          </li>
        );
      })}
    </ol>
  );
}
function Page({
  propertyId,
  reservationId,
  timeZone,
  focusList,
  cursors = [],
}: Props & { focusList: () => void; cursors?: string[] }) {
  const [expanded, setExpanded] = useState(false);
  const cursor = cursors.at(-1);
  const { state, refresh } = useOperatorQuery({
    session: "operator",
    operation: "U05",
    params: {
      path: { propertyId, reservationId },
      query: cursor ? { cursor } : {},
    },
  });
  if (state.status === "loading") return <div role="status">이력 조회 중</div>;
  if (state.status === "error" && [401, 403].includes(state.httpStatus))
    return <div role="alert">처리 이력 접근 불가</div>;
  if (
    state.status !== "success" ||
    (state.data.nextCursor && cursors.includes(state.data.nextCursor))
  )
    return (
      <>
        <div role="alert">처리 이력을 불러오지 못했습니다.</div>
        <Button variant="secondary" onClick={refresh}>
          이력 다시 조회
        </Button>
      </>
    );
  const { items, nextCursor } = state.data;
  if (!items.length && !nextCursor && !cursor)
    return <div role="status">처리 이력이 없습니다.</div>;
  return (
    <>
      <Timeline items={items} timeZone={timeZone} />
      {nextCursor &&
        (expanded ? (
          <Page
            key={nextCursor}
            focusList={focusList}
            propertyId={propertyId}
            reservationId={reservationId}
            timeZone={timeZone}
            cursors={[...cursors, nextCursor]}
          />
        ) : (
          <Button
            variant="secondary"
            onClick={() => {
              focusList();
              setExpanded(true);
            }}
          >
            이전 기록 더 보기
          </Button>
        ))}
    </>
  );
}
function HistoryList(props: Props) {
  const viewport = useRef<HTMLDivElement>(null);
  const content = useRef<HTMLDivElement>(null);
  const [scrollable, setScrollable] = useState(false);
  useEffect(() => {
    const list = viewport.current;
    if (!list || !content.current) return;
    const observer = new ResizeObserver(() => {
      setScrollable(list.scrollHeight > list.clientHeight);
    });
    observer.observe(list);
    observer.observe(content.current);
    return () => observer.disconnect();
  }, []);
  return (
    <div
      ref={viewport}
      className={styles.viewport}
      role={scrollable ? "group" : undefined}
      aria-label={scrollable ? "처리 이력 목록" : undefined}
      tabIndex={scrollable ? 0 : -1}
    >
      <div ref={content} className={styles.content}>
        <Page
          {...props}
          focusList={() => viewport.current?.focus({ preventScroll: true })}
        />
      </div>
    </div>
  );
}
export function History({
  children,
  ...props
}: Props & { children?: ReactNode }) {
  const [open, setOpen] = useState(false);
  return (
    <div className={open && children ? styles.split : undefined}>
      {children}
      <section aria-label="처리 이력" className={styles.panel}>
        <div className={styles.heading}>
          <h2>처리 이력</h2>
          <Button
            variant="secondary"
            aria-expanded={open}
            onClick={() => setOpen(!open)}
          >
            {open ? "이력 닫기" : "이력 보기"}
          </Button>
        </div>
        {open && <HistoryList {...props} />}
      </section>
    </div>
  );
}
