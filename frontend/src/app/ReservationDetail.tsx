"use client";
import { useState } from "react";
import { History } from "./History";
import { useRecheck } from "./Recheck";
import { Progress } from "./Progress";
import { AccessDenied } from "./ApprovalRecovery";
import { RoomChange } from "./RoomChange";
import Link from "next/link";
import { useOperatorQuery, type StayReady } from "@/shared/api";
import { Badge, QueryState } from "@/shared/ui";
import styles from "./detail.module.css";

type Detail = StayReady.components["schemas"]["Detail"];
const labels = {
  reservation: "예약",
  assignment: "배정",
  housekeeping: "정비",
  access: "출입",
  notice: "안내",
};
const states = { met: "충족", unmet: "실패", unknown: "미확인" };
import { reasons } from "./reasons";
export function DetailView({
  detail,
  timeZone,
}: {
  detail: Detail;
  timeZone: string;
}) {
  const clock = new Intl.DateTimeFormat("ko-KR", {
    timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  });
  function stamp(value: string | null) {
    return value ? (
      <time dateTime={value}>{clock.format(new Date(value))}</time>
    ) : (
      "확인 기록 없음"
    );
  }
  const room = detail.roomId ? detail.roomId + "호" : "객실 미배정";
  return (
    <div className={styles.detail}>
      <section aria-label="입실 정보">
        <div className={styles.title}>
          <h2>
            예약 {detail.reservationId} · {room}
          </h2>
          <Badge tone={detail.readiness === "ready" ? "ready" : "normal"}>
            {detail.readiness === "ready" ? "준비 완료" : "미준비"}
          </Badge>
          <Badge tone={detail.priority}>
            {
              { normal: "일반 대기", watch: "주의", urgent: "긴급" }[
                detail.priority
              ]
            }
          </Badge>
        </div>
        <dl>
          <div>
            <dt>입실 예정</dt>
            <dd>{stamp(detail.checkInAt)}</dd>
          </div>
          <div>
            <dt>마지막 검사</dt>
            <dd>{stamp(detail.lastCheckedAt)}</dd>
          </div>
        </dl>
        {detail.recommendedAction && (
          <div className={styles.action}>
            <strong>권장 조치</strong> {detail.recommendedAction}
          </div>
        )}
      </section>
      <section aria-label="준비 조건">
        <h2>준비 조건</h2>
        <ul>
          {(Object.keys(labels) as (keyof typeof labels)[]).map((key) => {
            const { status, lastConfirmedAt, reasonCode } =
              detail.conditions[key];
            return (
              <li key={key} className={styles.row}>
                <strong>{labels[key]}</strong>
                <b data-state={status}>
                  <span aria-hidden="true">
                    {{ met: "✓", unmet: "×", unknown: "?" }[status]}
                  </span>{" "}
                  {states[status]}
                </b>
                <div>
                  {reasonCode
                    ? (key === "housekeeping" ? room + " " : "") +
                      (reasons.get(reasonCode) ?? reasonCode)
                    : null}
                </div>
                <small>마지막 확인 · {stamp(lastConfirmedAt)}</small>
              </li>
            );
          })}
        </ul>
      </section>
    </div>
  );
}
type Props = {
  propertyId: string;
  search: string;
  changeId?: string;
  reservationId: string;
  timeZone: string;
};
type Change = StayReady.components["schemas"]["Change"];
export function ReservationDetail(props: Props) {
  return (
    <DetailSession
      key={JSON.stringify([
        props.propertyId,
        props.reservationId,
        props.changeId,
      ])}
      {...props}
    />
  );
}
function DetailSession(props: Props) {
  const [completed, setCompleted] = useState<Change>();
  if (completed && props.changeId)
    return (
      <Progress
        change={completed}
        propertyId={props.propertyId}
        changeId={props.changeId}
        timeZone={props.timeZone}
        onRefresh={() => setCompleted(undefined)}
      />
    );
  return <LiveDetail {...props} onCompleted={setCompleted} />;
}
function LiveDetail({
  propertyId,
  search,
  changeId,
  reservationId,
  timeZone,
  onCompleted,
}: Props & { onCompleted: (change: Change) => void }) {
  const [verified, setVerified] = useState(false);
  const { state, refresh } = useOperatorQuery({
    session: "operator",
    operation: "U04",
    params: { path: { propertyId, reservationId } },
  });
  const recheck = useRecheck({ propertyId, reservationId });
  if (
    !changeId &&
    state.status === "error" &&
    (state.httpStatus === 401 || state.httpStatus === 403)
  )
    return <AccessDenied status={state.httpStatus} />;
  if (
    !changeId &&
    recheck.blocking &&
    !(state.status === "error" && state.httpStatus === 404)
  )
    return recheck.blocking;
  if (state.status === "loading") return <QueryState state="loading" />;
  if (state.status === "error") {
    if (changeId && (state.httpStatus === 401 || state.httpStatus === 403))
      return <AccessDenied status={state.httpStatus} />;
    if (state.httpStatus === 403)
      return (
        <section role="alert">
          <h2>접근 불가</h2>
          <Link href="/" prefetch={false}>
            지점 선택
          </Link>
        </section>
      );
    if (state.httpStatus === 404)
      return (
        <>
          <section role="status">
            <h2>
              {state.code === "reservation-cancelled"
                ? "예약 취소"
                : "대상 없음"}
            </h2>
            <p>입실 목록에서 다른 예약을 선택하세요.</p>
          </section>
          {(state.code === "reservation-cancelled" ||
            state.code === "resource-not-found") && (
            <History
              propertyId={propertyId}
              reservationId={reservationId}
              timeZone={timeZone}
            />
          )}
        </>
      );
  }
  const detail =
    state.status === "success"
      ? state.data
      : changeId && state.status === "error"
        ? state.previous
        : undefined;
  if (!detail || detail.reservationId !== reservationId)
    return <QueryState state="failed" onRetry={refresh} />;
  if (changeId && !verified && detail.activeRoomChangeId === changeId)
    setVerified(true);
  if (changeId)
    return detail.activeRoomChangeId === changeId ||
      (verified && detail.activeRoomChangeId === null) ? (
      <RoomChange
        stale={state.status === "error"}
        onCompleted={onCompleted}
        timeZone={timeZone}
        detail={detail}
        propertyId={propertyId}
        changeId={changeId}
        reason={
          detail.reasonCodes
            .map((code) => reasons.get(code) ?? code)
            .join(" · ") ||
          detail.recommendedAction ||
          "변경 사유 미확인"
        }
        refreshDetail={refresh}
      />
    ) : (
      <section role="alert">현재 활성 변경이 아닙니다.</section>
    );
  return (
    <>
      {detail.activeRoomChangeId && (
        <Link
          prefetch={false}
          href={
            "/properties/" +
            encodeURIComponent(propertyId) +
            "/arrivals/" +
            encodeURIComponent(reservationId) +
            "/room-changes/" +
            encodeURIComponent(detail.activeRoomChangeId) +
            search
          }
        >
          객실 변경 확인 →
        </Link>
      )}
      <History
        propertyId={propertyId}
        reservationId={reservationId}
        timeZone={timeZone}
      >
        <div>
          <DetailView detail={detail} timeZone={timeZone} />
          {recheck.control}
        </div>
      </History>
    </>
  );
}
