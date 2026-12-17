export const scenarios = [
  { name: "home", path: "/", ready: "지점 나" },
  { name: "arrivals", path: "/properties/ga/arrivals", ready: "예약 A" },
  {
    name: "arrival-detail",
    path: "/properties/ga/arrivals/C?priority=urgent&readiness=not-ready",
    ready: "1207호 검수 미완료",
  },
  {
    name: "detail-ready",
    path: "/properties/ga/arrivals/A",
    ready: "준비 완료",
  },
  {
    name: "detail-unknown",
    path: "/properties/ga/arrivals/unknown",
    ready: "원본 시스템 응답 없음",
  },
  {
    name: "detail-missing",
    path: "/properties/ga/arrivals/missing",
    ready: "대상 없음",
  },
  {
    name: "detail-error",
    path: "/properties/ga/arrivals/A",
    ready: "다시 조회",
  },
  {
    name: "arrivals-filtered",
    path: "/properties/ga/arrivals?priority=urgent&readiness=not-ready",
    ready: "예약 C",
  },
  {
    name: "arrivals-empty",
    path: "/properties/ga/arrivals?priority=urgent&readiness=ready",
    ready: "조건에 맞는 예약이 없습니다",
  },
  {
    name: "arrivals-error",
    path: "/properties/ga/arrivals",
    ready: "다시 조회",
  },
  {
    name: "summary-error",
    path: "/properties/ga/arrivals",
    ready: "다시 조회",
  },
  { name: "denied", path: "/properties/other/arrivals", ready: "접근 불가" },
  { name: "empty-properties", path: "/", ready: "허용 지점 없음" },
  { name: "forbidden", path: "/", ready: "접근 불가" },
  { name: "properties-error", path: "/", ready: "다시 조회" },
];
export const sizes = [
  [360, 800],
  [390, 844],
  [768, 1024],
  [1280, 720],
  [1440, 900],
  [1920, 1080],
] as const;
