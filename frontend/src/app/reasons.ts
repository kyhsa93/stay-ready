export const reasons = new Map(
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
  }),
);
