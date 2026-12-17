"use client";
import { type StayReady, useOperatorQuery } from "@/shared/api";
import { Badge, Button, QueryState } from "@/shared/ui";
import { AccessDenied } from "./ApprovalRecovery";
import { reasons } from "./reasons";
import styles from "./change.module.css";
type Change = StayReady.components["schemas"]["Change"];
const stages = {
  review: "승인 대기",
  "awaiting-confirmations": "배정과 회수 확인 중",
  "preparing-access": "새 권한 준비 중",
  "dispatching-notice": "안내 발송 중",
  rechecking: "재검증 중",
  completed: "변경 처리 완료",
  blocked: "변경 중단",
  cancelled: "변경 취소",
};
const tasks = new Map(
  Object.entries({
    "assignment-change": "배정",
    "access-revocation": "회수",
    "access-grant": "발급",
    "guest-notice": "안내",
  }),
);
const labels = {
  scheduled: "예정",
  "in-flight": "진행 중",
  unknown: "미확인",
  succeeded: "완료",
  "transient-failure": "재시도 대기",
  "permanent-failure": "실패",
  cancelled: "취소",
};
const formatter = (timeZone: string) =>
  new Intl.DateTimeFormat("ko-KR", {
    timeZone,
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  });
function Verdict({
  clock,
  propertyId,
  reservationId,
  changeId,
}: {
  clock: Intl.DateTimeFormat;
  propertyId: string;
  reservationId: string;
  changeId: string;
}) {
  const { state, refresh } = useOperatorQuery({
    session: "operator",
    operation: "U04",
    completedChangeId: changeId,
    params: { path: { propertyId, reservationId } },
  });
  if (
    state.status === "error" &&
    (state.httpStatus === 401 || state.httpStatus === 403)
  )
    return <AccessDenied status={state.httpStatus} />;
  if (state.status === "error" && state.code === "reservation-cancelled")
    return <p role="status">예약 취소</p>;
  if (state.status === "loading") return <p role="status">재검증 중</p>;
  if (state.status !== "success" || state.data.reservationId !== reservationId)
    return <QueryState state="failed" onRetry={refresh} />;
  const detail = state.data;
  return (
    <section role="status">
      <h2>{detail.readiness === "ready" ? "준비 완료" : "미준비"}</h2>
      <p>
        {detail.roomId ? detail.roomId + "호" : "객실 미배정"}{" "}
        {detail.reasonCodes
          .map((code) => reasons.get(code) ?? code)
          .join(" · ")}
      </p>
      마지막 검사{" "}
      {detail.lastCheckedAt
        ? clock.format(new Date(detail.lastCheckedAt))
        : "기록 없음"}
    </section>
  );
}
export function Progress({
  timeZone,
  change,
  propertyId,
  changeId,
  onRefresh,
}: {
  timeZone: string;
  change: Change;
  propertyId: string;
  changeId: string;
  onRefresh: () => void;
}) {
  const clock = formatter(timeZone);
  const { operations, stage } = change;
  const pending = (kind: string) =>
    operations.some((op) => op.kind === kind && op.status !== "succeeded");
  const revoke = pending("access-revocation");
  const wait =
    stage === "awaiting-confirmations" ||
    revoke ||
    pending("assignment-change");
  const active = stage !== "completed" && stage !== "cancelled";
  return (
    <div className={styles.body}>
      <section>
        <h2>{stages[stage]}</h2>
        <p>예약 {change.reservationId}</p>
        {active &&
          (stage === "blocked" ||
            operations.some((op) =>
              ["unknown", "permanent-failure", "transient-failure"].includes(
                op.status,
              ),
            )) && <Badge tone="urgent">긴급</Badge>}
        {change.blockedReason && (
          <p>{reasons.get(change.blockedReason) ?? change.blockedReason}</p>
        )}
        <ul>
          {operations.map((op, index) => (
            <li key={index}>
              <strong>
                {tasks.get(op.kind) ?? op.kind} {labels[op.status]}
              </strong>
              <small>
                마지막 확인 {clock.format(new Date(op.lastUpdatedAt))}
              </small>
            </li>
          ))}
        </ul>
        {active && wait && <p>새 권한 보류</p>}
        {active &&
          (wait || stage === "preparing-access" || pending("access-grant")) && (
            <p>안내 보류</p>
          )}
        {active && (
          <Button variant="secondary" onClick={onRefresh}>
            {revoke ? "회수 재조회" : "다시 조회"}
          </Button>
        )}
      </section>
      {stage === "completed" && (
        <Verdict
          clock={clock}
          propertyId={propertyId}
          reservationId={change.reservationId}
          changeId={changeId}
        />
      )}
    </div>
  );
}
