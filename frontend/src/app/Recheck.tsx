"use client";
import {
  useState,
  useLayoutEffect,
  useRef,
  useEffect,
  useCallback,
} from "react";
import {
  operatorClient,
  useOperatorQuery,
  invalidateProperty,
  type StayReady,
} from "@/shared/api";
import { Button } from "@/shared/ui";
import { AccessDenied } from "./ApprovalRecovery";
import { reasons } from "./reasons";
type Check = StayReady.components["schemas"]["Check"];
type Target = { propertyId: string; reservationId: string };
type Result =
  | {
      status:
        "idle" | "sending" | "unknown" | "missing" | "invalid" | "excluded";
    }
  | { status: "denied"; code: 401 | 403 }
  | Check;
function checkKey() {
  if (typeof crypto.randomUUID === "function") return crypto.randomUUID();
  // HTTP 개발 환경에서도 UUID v4의 버전과 변형 비트를 유지한다.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (byte) =>
    byte.toString(16).padStart(2, "0"),
  ).join("");
  return [
    hex.slice(0, 8),
    hex.slice(8, 12),
    hex.slice(12, 16),
    hex.slice(16, 20),
    hex.slice(20),
  ].join("-");
}
export function matchesLocation(
  { propertyId, reservationId }: Target,
  id: string,
  location: string | null,
) {
  return (
    !!id &&
    location ===
      "/api/v1/properties/" +
        encodeURIComponent(propertyId) +
        "/reservations/" +
        encodeURIComponent(reservationId) +
        "/readiness-checks/" +
        encodeURIComponent(id)
  );
}
function failure(code: number): Result {
  if (code === 401 || code === 403) return { status: "denied", code };
  if (code === 404) return { status: "missing" };
  if (code === 400) return { status: "invalid" };
  return { status: "unknown" };
}
function Tracker({
  target,
  checkId,
  finish,
}: {
  target: Target;
  checkId: string;
  finish: (res: Result) => void;
}) {
  const { state, refresh } = useOperatorQuery({
    session: "operator",
    operation: "U08",
    params: { path: { ...target, checkId } },
  });
  const check = state.status === "success" ? state.data : undefined;
  const code = state.status === "error" ? state.httpStatus : 0;
  useEffect(() => {
    if ([401, 403, 404].includes(code)) finish(failure(code));
    else if (check?.id === checkId && check.status !== "pending") finish(check);
  }, [check, checkId, code, finish]);
  if (
    state.status === "timeout" ||
    state.status === "error" ||
    (check && check.id !== checkId)
  )
    return (
      <div role="alert">
        검사 결과 미확인 <Button onClick={refresh}>조회 재개</Button>
      </div>
    );
  return <strong role="status">입실 준비 재검사 중</strong>;
}
export function Recheck({
  result,
  submit,
}: {
  result: Result;
  submit: () => void;
}) {
  return (
    <section aria-label="입실 준비 재검사">
      {result.status === "unknown" && <p role="alert">재검사 접수 미확인</p>}
      {result.status === "invalid" && (
        <p role="alert">요청 정보를 확인하세요.</p>
      )}
      {result.status === "failed" && (
        <p role="alert">
          재검사 실패 · {reasons.get(result.reasonCode) ?? result.reasonCode}
        </p>
      )}
      {result.status === "superseded" && (
        <p role="status">최신 검사로 대체됨 · {result.supersededByCheckId}</p>
      )}
      {result.status === "completed" && <p role="status">재검사 완료</p>}
      <Button disabled={result.status === "sending"} onClick={submit}>
        {result.status === "unknown"
          ? "같은 요청 복구"
          : result.status === "sending"
            ? "재검사 요청 중"
            : "입실 준비 재검사"}
      </Button>
    </section>
  );
}
export function useRecheck({ propertyId, reservationId }: Target) {
  const [result, set] = useState<Result>({ status: "idle" });
  const key = useRef<string | null>(null);
  const lock = useRef(false);
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const finish = useCallback((next: Result) => {
    if (!mounted.current) return;
    lock.current = false;
    if (next.status !== "unknown") key.current = null;
    set(
      next.status === "completed" && next.readiness === "excluded"
        ? { status: "excluded" }
        : next,
    );
  }, []);
  useLayoutEffect(() => {
    if (
      ["failed", "completed", "superseded", "excluded", "missing"].includes(
        result.status,
      )
    )
      invalidateProperty("operator", propertyId, reservationId);
  }, [result, propertyId, reservationId]);
  const target = { propertyId, reservationId };
  async function submit() {
    if (lock.current) return;
    lock.current = true;

    set({ status: "sending" });
    try {
      key.current ??= checkKey();
      const { response, data } = await operatorClient.POST(
        "/api/v1/properties/{propertyId}/arrivals/{reservationId}/readiness-checks",
        {
          params: { path: target, header: { "Idempotency-Key": key.current } },
        },
      );
      if (!mounted.current) return;
      if (
        !data ||
        ![200, 201].includes(response.status) ||
        !matchesLocation(target, data.id, response.headers.get("Location"))
      ) {
        finish(failure(response.status));
        return;
      }
      if (data.status === "pending")
        invalidateProperty("operator", propertyId, reservationId);
      finish(data);
    } catch {
      finish({ status: "unknown" });
    }
  }
  let blocking;
  if (result.status === "denied")
    blocking = <AccessDenied status={result.code} />;
  if (result.status === "missing" || result.status === "excluded")
    blocking = (
      <section role="status">
        <h2>
          {result.status === "excluded"
            ? "예약 취소 · 재검사 대상 제외"
            : "재검사 대상 없음"}
        </h2>
        <p>입실 목록에서 다른 예약을 선택하세요.</p>
      </section>
    );
  if (result.status === "pending")
    blocking = (
      <section>
        <Tracker target={target} checkId={result.id} finish={finish} />
      </section>
    );
  const control = <Recheck result={result} submit={submit} />;
  if (result.status === "unknown" || result.status === "sending")
    blocking = control;
  return { blocking, control };
}
