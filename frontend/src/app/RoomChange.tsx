"use client";
import { useRef, useState } from "react";
import { operatorClient, useOperatorQuery, type StayReady } from "@/shared/api";
import { ConfirmDialog, Button, QueryState, Badge } from "@/shared/ui";
import styles from "./change.module.css";

type Schema = StayReady.components["schemas"];
type ViewProps = {
  propertyId: string;
  changeId: string;
  change: Schema["Change"];
  reason: string;
  roomId: string | null;
  version: number;
  onRefresh: () => void;
};
const revocation = new Map(
  Object.entries({
    scheduled: "예정",
    "in-flight": "진행 중",
    unknown: "미확인",
    succeeded: "완료",
    "transient-failure": "재시도 대기",
    "permanent-failure": "실패",
    cancelled: "취소",
  }),
);
export function ChangeView({
  propertyId,
  changeId,
  change,
  reason,
  roomId,
  version,
  onRefresh,
}: ViewProps) {
  const blockedMessage =
    change.blockedReason === "no-eligible-room"
      ? "대체 가능 객실 없음"
      : change.blockedReason === "candidate-source-unknown"
        ? "대체 객실 정보 미확인"
        : change.stage === "blocked"
          ? "객실 변경 처리 차단"
          : "선택 가능한 제안 없음";
  const [selected, setSelected] = useState<Schema["Proposal"]>();
  const proposals =
    change.stage === "review"
      ? change.proposals.filter(
          (p) =>
            p.status === "pending" && p.expectedReservationVersion === version,
        )
      : [];
  const lock = useRef(false);
  const [pending, setPending] = useState(false);
  const [result, setResult] = useState<{ ok: boolean; message: string }>();
  async function approve() {
    if (!selected || !proposals.includes(selected) || lock.current) return;
    lock.current = true;
    setPending(true);
    const {
      id: proposalId,
      expectedReservationVersion,
      roomId: target,
    } = selected;
    let outcome = { ok: false, message: "승인 결과 미확인" };
    try {
      const { data, response } = await operatorClient.PUT(
        "/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval",
        {
          params: { path: { propertyId, changeId, proposalId } },
          body: { expectedReservationVersion },
          signal: AbortSignal.timeout(15000),
        },
      );
      if (
        data &&
        [200, 201].includes(response.status) &&
        data.changeId === changeId &&
        data.proposalId === proposalId &&
        data.roomId === target &&
        data.expectedReservationVersion === expectedReservationVersion
      ) {
        outcome = { ok: true, message: selected.roomLabel + " 승인 기록" };
      } else if (response.status === 409)
        outcome.message = "이 제안은 더 이상 유효하지 않습니다.";
      else if (response.status === 503) outcome.message = "승인 요청 미접수";
    } catch {
      outcome.message = "승인 결과 미확인";
    }
    setSelected(undefined);
    setPending(false);
    setResult(outcome);
  }
  const revoke = change.operations.find((o) => o.kind === "access-revocation");
  return (
    <div className={styles.body}>
      <section>
        <h2>현재 객실 {roomId ? roomId + "호" : "미배정"}</h2>
        <p>
          예약 {change.reservationId} · {reason}
        </p>
        {revoke && <div>이전 권한 회수 · {revocation.get(revoke.status)}</div>}
      </section>
      <section>
        {result ? (
          <div role={result.ok ? "status" : "alert"}>
            <h2>{result.message}</h2>
            <p>
              {result.ok
                ? "배정과 입실 준비 상태를 별도로 확인하세요."
                : "변경 상태를 다시 조회하세요."}
            </p>
          </div>
        ) : proposals.length ? (
          <>
            <h2>대체 객실 선택</h2>
            {proposals.map((p) => (
              <label className={styles.choice} key={p.id}>
                <input
                  type="radio"
                  name="proposal"
                  disabled={pending}
                  checked={p === selected}
                  onChange={() => setSelected(p)}
                />
                추천 객실 {p.roomLabel}
              </label>
            ))}
            {selected && proposals.includes(selected) && (
              <>
                <p role="status">승인 대상 · {selected.roomLabel}</p>
                <div className={styles.approve}>
                  <ConfirmDialog
                    trigger="승인 검토"
                    title={selected.roomLabel + "로 변경할까요?"}
                    pending={pending}
                    onConfirm={approve}
                  >
                    <strong>예약 {change.reservationId}</strong>
                    <div className={styles.compare}>
                      <span>이전 {roomId ? roomId + "호" : "미배정"}</span>
                      <span>새 {selected.roomLabel}</span>
                    </div>
                    승인 후에도 배정과 입실 준비 상태를 확인해야 합니다.
                  </ConfirmDialog>
                </div>
              </>
            )}
          </>
        ) : change.stage === "review" || change.stage === "blocked" ? (
          <>
            <Badge tone="urgent">긴급</Badge>
            <h2>{blockedMessage}</h2>
            <p>
              {change.blockedReason === "candidate-source-unknown"
                ? "객실 가용 여부를 확인하지 못했습니다."
                : change.blockedReason === "assignment-superseded"
                  ? "기존 배정이 변경되었습니다."
                  : change.blockedReason === "no-eligible-room"
                    ? reason
                    : change.blockedReason || "최신 제안을 다시 조회하세요."}
            </p>
          </>
        ) : (
          <h2>변경 상태 · {change.stage}</h2>
        )}
        <Button variant="secondary" disabled={pending} onClick={onRefresh}>
          다시 조회
        </Button>
      </section>
    </div>
  );
}
export function RoomChange({
  detail,
  propertyId,
  changeId,
  reason,
  refreshDetail,
}: {
  detail: Schema["Detail"];
  propertyId: string;
  changeId: string;
  reason: string;
  refreshDetail: () => void;
}) {
  const { state } = useOperatorQuery({
    session: "operator",
    operation: "U06",
    params: { path: { propertyId, changeId } },
  });
  if (state.status === "timeout")
    return (
      <section role="alert">
        결과 미확인 <Button onClick={refreshDetail}>조회 재개</Button>
      </section>
    );
  if (state.status === "error") {
    if (state.httpStatus === 403)
      return <section role="alert">접근 불가</section>;
    if (state.httpStatus === 404)
      return <section role="alert">변경 건을 찾을 수 없습니다.</section>;
    return <QueryState state="failed" onRetry={refreshDetail} />;
  }
  if (state.status !== "success") return <QueryState state="loading" />;
  if (state.data.reservationId !== detail.reservationId)
    return <section role="alert">예약 정보가 일치하지 않습니다.</section>;
  return (
    <ChangeView
      propertyId={propertyId}
      changeId={changeId}
      change={state.data}
      reason={reason}
      roomId={detail.roomId}
      version={detail.reservationVersion}
      onRefresh={refreshDetail}
    />
  );
}
