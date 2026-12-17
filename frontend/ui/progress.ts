export const progressScreens = {
  revoke: "회수 미확인",
  failure: "발급 실패",
  retry: "발급 재시도 대기",
  unknown: "발급 미확인",
  checking: "재검증 중",
  ready: "준비 완료",
  withdrawn: "1205호 검수 미완료",
  cancelled: "변경 취소",
};
export function progressChange(id: string) {
  const key = id.slice("progress-".length);
  const op = (kind: string, status = "succeeded") => ({
    kind,
    status,
    lastUpdatedAt: "2026-12-16T15:33:00+09:00",
  });
  const operations = [
    op("assignment-change"),
    op("access-revocation", key === "revoke" ? "unknown" : "succeeded"),
  ];
  const errors = new Map(
    Object.entries({
      failure: "permanent-failure",
      retry: "transient-failure",
      unknown: "unknown",
    }),
  );
  if (key !== "revoke") operations.push(op("access-grant", errors.get(key)));
  if (["checking", "ready", "withdrawn"].includes(key))
    operations.push(op("guest-notice"));
  return {
    reservationId: id,
    stage:
      key === "revoke"
        ? "awaiting-confirmations"
        : key === "failure"
          ? "blocked"
          : errors.has(key)
            ? "preparing-access"
            : key === "checking"
              ? "rechecking"
              : key === "cancelled"
                ? "cancelled"
                : "completed",
    operations,
    blockedReason: null,
    proposals: [],
  };
}
