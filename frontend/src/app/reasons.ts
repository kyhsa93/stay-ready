const reasons = new Map(
  Object.entries({
    "cleaning-incomplete": "청소 미완료",
    "inspection-incomplete": "검수 미완료",
    "grant-missing": "현재 권한 누락",
    "grant-room-mismatch": "배정 객실과 출입 권한 불일치",
    "previous-grant-not-revoked": "이전 출입 권한 회수 필요",
    "notice-missing": "현재 객실 안내 발송 기록 없음",
    "overlapping-assignment": "숙박 기간 중 이중 배정",
    "partial-assignment": "숙박 기간 전체 배정 미충족",
    unassigned: "객실 미배정",
    fault: "시설 고장",
    "out-of-service": "객실 사용 불가",
    expired: "확인 정보 만료",
    "source-unavailable": "원본 시스템 응답 없음",
    "assignment-unavailable": "객실 배정 정보 확인 불가",
    "reservation-unavailable": "예약 정보 확인 불가",
    "invalid-observation-time": "확인 시각 오류",
    "assignee-missing": "정비 담당자 미지정",
    "room-mismatch": "객실 불일치",
    "newer-check": "더 최근 검사로 대체",
    "assignment-superseded": "객실 배정 변경",
    "candidate-source-unknown": "대체 객실 정보 확인 불가",
    "no-eligible-room": "배정 가능한 대체 객실 없음",
    "candidate-ineligible": "대체 객실 조건 미충족",
    "invalid-period": "숙박 기간 오류",
    "invalid-reservation": "예약 정보 오류",
    "not-today": "당일 입실 대상 아님",
    "permanent-failure": "처리 실패",
    "reservation-cancelled": "예약 취소",
    "reservation-changed": "예약 변경",
    "reservation-version-changed": "예약 버전 변경",
    "proposal-unavailable": "대체 객실 제안 확인 불가",
    "operation-conflict": "처리 충돌",
    "approval-conflict": "승인 충돌",
    blocked: "처리 보류",
    unknown: "처리 결과 미확인",
    "check-execution-failed": "입실 준비 검사 실행 실패",
    "housekeeping-delay": "정비 지연",
    "batch-execution-failed": "일괄 검사 실행 실패",
    cancelled: "취소",
    excluded: "검사 대상 제외",
  }),
);

export function reasonLabel(code: string) {
  return reasons.get(code) ?? "사유 확인 필요";
}

export function reasonList(codes: string[]) {
  return [...new Set(codes.map(reasonLabel))].join(" · ");
}
