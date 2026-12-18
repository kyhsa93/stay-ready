import { arrivalSamples } from "./arrivalSamples";
import { historyCases } from "./history";
import { recheckScreens } from "./recheck";
import { recoveryCases } from "./recovery";
import { progressScreens } from "./progress";
export const scenarios = [
  ...Object.entries({
    report: "run1 · 표본 10건",
    zero: "run1 · 표본 0건",
    denied: "평가 권한이 필요합니다.",
  }).map(([key, ready]) => ({
    name: "evaluation-" + key,
    path: "/evaluation-runs/run1",
    ready,
  })),
  ...Object.entries(historyCases).map(([key, ready]) => ({
    name: "history-" + key,
    path: "/properties/ga/arrivals/A",
    ready,
  })),
  ...Object.entries(recheckScreens).map(([key, ready]) => ({
    name: "recheck-" + key,
    path: "/properties/ga/arrivals/C?priority=urgent&readiness=not-ready",
    ready,
  })),
  ...Object.entries(recoveryCases).map(([key, ready]) => ({
    name: "recovery-" + key,
    path: "/properties/ga/arrivals/fault/room-changes/fault",
    ready,
  })),
  ...Object.entries(progressScreens).map(([key, ready]) => ({
    name: "progress-" + key,
    path:
      "/properties/ga/arrivals/progress-" +
      key +
      "/room-changes/progress-" +
      key,
    ready,
  })),
  ...Object.entries({
    dialog: "1205호로 변경할까요?",
    stale: "최신 예약 확인 후 승인할 수 있습니다.",
    interrupted: "예약 정보 갱신 중 · 승인 보류",
    success: "1205호 승인 기록",
    pending: "승인 요청 중",
    unknown: "승인 결과 미확인",
  }).map(([key, ready]) => ({
    name: "approval-" + key,
    path: "/properties/ga/arrivals/fault/room-changes/fault",
    ready,
  })),
  ...Object.entries({
    fault: "추천 객실 1205호",
    unverified: "대체 객실 정보 미확인",
    blocked: "객실 변경 처리 차단",
    empty: "대체 가능 객실 없음",
    mismatch: "예약 정보가 일치하지 않습니다.",
    error: "다시 조회",
    gone: "변경 건을 찾을 수 없습니다.",
  }).map(([id, ready]) => ({
    name: "change-" + id,
    path: "/properties/ga/arrivals/" + id + "/room-changes/" + id,
    ready,
  })),
  {
    name: "change-selected",
    path: "/properties/ga/arrivals/fault/room-changes/fault",
    ready: "승인 대상 · 1205호",
  },
  {
    name: "change-inactive",
    path: "/properties/ga/arrivals/A/room-changes/old",
    ready: "현재 활성 변경이 아닙니다.",
  },
  { name: "home", path: "/", ready: "지점 나" },
  ...Object.entries({
    new: "1203호 · 청소 필요",
    empty: "수신한 알림이 없습니다.",
    error: "알림 다시 조회",
  }).map(([id, ready]) => ({
    name: "notifications-" + id,
    path: "/properties/ga/arrivals",
    ready,
  })),
  ...arrivalSamples,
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
