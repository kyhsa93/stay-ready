"use client";
import { useRef, useState } from "react";
import { useOperatorQuery, type StayReady } from "@/shared/api";
import { Button } from "@/shared/ui";
import styles from "./notifications.module.css";

type Item = StayReady.components["schemas"]["Notification"];
const sources = {
  housekeeping: "객실 정비",
  pms: "예약 관리",
  access: "출입 관리",
  messaging: "고객 안내",
};
const events = {
  RoomConditionChanged: "정비 상태 변경",
  ReservationChanged: "예약 변경",
  ReservationCancelled: "예약 취소",
  AssignmentChanged: "객실 배정 변경",
  AccessGrantPrepared: "출입 권한 발급",
  AccessGrantRevoked: "출입 권한 회수",
  GuestNoticeDispatched: "고객 안내 발송",
};
function title(item: Item) {
  if (item.eventType === "RoomConditionChanged") {
    if (item.outOfService) return "객실 사용 불가";
    if (item.cleaned === false) return "청소 필요";
    if (item.inspected === false) return "검수 필요";
    if (item.cleaned && item.inspected) return "청소·검수 완료";
  }
  return events[item.eventType];
}
function key(item: Item) {
  return JSON.stringify([item.producer, item.eventId]);
}
function readIds(storageKey: string) {
  if (typeof window === "undefined") return new Set<string>();
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(storageKey) ?? "[]");
    if (Array.isArray(saved) && saved.every((v) => typeof v === "string"))
      return new Set<string>(saved);
  } catch {}
  return new Set<string>();
}
export function Bell({
  count,
  onClick,
}: {
  count: number;
  onClick: () => void;
}) {
  return (
    <Button
      className={styles.bell}
      variant="secondary"
      aria-haspopup="dialog"
      aria-label={count ? "알림 센터, 미확인 " + count + "건" : "알림 센터"}
      onClick={onClick}
    >
      <svg
        viewBox="0 0 24 24"
        width="20"
        height="20"
        aria-hidden="true"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.8"
        strokeLinecap="round"
        strokeLinejoin="round"
      >
        <path d="M6 9a6 6 0 0 1 12 0c0 6 3 6 3 8H3c0-2 3-2 3-8ZM10 20a2.5 2.5 0 0 0 4 0" />
      </svg>
      알림{count > 0 && <b>{count}</b>}
    </Button>
  );
}
export function Notifications({
  propertyId,
  timeZone,
}: {
  propertyId: string;
  timeZone: string;
}) {
  const storageKey = "stayready:notifications:" + propertyId;
  const [seen, setSeen] = useState(() => readIds(storageKey));
  const [temporary, setTemporary] = useState(false);
  const dialog = useRef<HTMLDialogElement>(null);
  const { state, refresh } = useOperatorQuery({
    session: "operator",
    operation: "U12",
    params: { path: { propertyId } },
  });
  const items = state.status === "success" ? state.data.items : [];
  const unread = items.filter((item) => !seen.has(key(item)));
  function mark(entries: Item[]) {
    const next = new Set([
      ...seen,
      ...readIds(storageKey),
      ...entries.map(key),
    ]);
    const ids = items.map(key).filter((id) => next.has(id));
    setSeen(new Set(ids));
    try {
      localStorage.setItem(storageKey, JSON.stringify(ids));
    } catch {
      setTemporary(true);
    }
  }
  const clock = new Intl.DateTimeFormat("ko-KR", {
    timeZone,
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hourCycle: "h23",
  });
  return (
    <>
      <Bell count={unread.length} onClick={() => dialog.current?.showModal()} />
      <div className={styles.live} role="status">
        {unread.length > 0 &&
          "미확인 알림 " + unread.length + "건 · " + title(unread[0])}
      </div>
      <dialog className={styles.center} ref={dialog} aria-label="알림 센터">
        <div className={styles.bar}>
          <h2>알림 센터</h2>
          <Button variant="secondary" onClick={() => dialog.current?.close()}>
            닫기
          </Button>
        </div>
        <div className={styles.summary}>
          최근 외부 이벤트 · 최대 30건
          {items.length > 0 && (
            <button
              type="button"
              disabled={!unread.length}
              onClick={() => mark(items)}
            >
              모두 읽음
            </button>
          )}
        </div>
        {temporary && (
          <div role="status">읽음 상태는 이 화면에서만 유지됩니다.</div>
        )}
        {state.status === "loading" ? (
          <p>알림 조회 중</p>
        ) : state.status !== "success" ? (
          <div role="alert">
            <p>알림을 불러오지 못했습니다.</p>
            <Button onClick={refresh}>알림 다시 조회</Button>
          </div>
        ) : items.length === 0 ? (
          <p>수신한 알림이 없습니다.</p>
        ) : (
          <ol aria-label="최근 알림">
            {items.map((item) => {
              const read = seen.has(key(item));
              return (
                <li key={key(item)} data-read={read}>
                  <div>
                    <div className={styles.meta}>
                      {sources[item.producer]}
                      <time dateTime={item.receivedAt}>
                        {clock.format(new Date(item.receivedAt))}
                      </time>
                    </div>
                    <strong>
                      {item.roomId && item.roomId + "호 · "}
                      {title(item)}
                    </strong>
                    {item.reservationId && (
                      <small>예약 {item.reservationId}</small>
                    )}
                  </div>
                  <button
                    type="button"
                    disabled={read}
                    onClick={() => mark([item])}
                  >
                    {read ? "읽음" : "읽음 처리"}
                  </button>
                </li>
              );
            })}
          </ol>
        )}
      </dialog>
    </>
  );
}
