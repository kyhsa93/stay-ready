import { it, expect, afterEach } from "vitest";
import { render, screen, cleanup } from "@testing-library/react";
import { DetailView } from "./ReservationDetail";
import meta from "./ReservationDetail.stories";
const { detail, timeZone } = meta.args;
afterEach(cleanup);
it("정상 예약에는 조작을 요청하지 않는다", () => {
  render(<DetailView detail={detail} timeZone={timeZone} />);
  expect(screen.getAllByRole("listitem")).toHaveLength(5);
  expect(screen.queryByText("권장 조치")).toBeNull();
  expect(screen.queryByRole("button")).toBeNull();
});
it.each([
  ["assignment", "overlapping-assignment", "이중 배정"],
  ["housekeeping", "cleaning-incomplete", "1203호 청소 미완료"],
  ["housekeeping", "inspection-incomplete", "1203호 검수 미완료"],
  ["access", "grant-missing", "현재 권한 누락"],
  ["access", "grant-room-mismatch", "출입 권한 불일치"],
  ["notice", "notice-missing", "안내 발송 기록 없음"],
] as const)("%s 실패 사유 %s 표시", (key, reasonCode, text) => {
  render(
    <DetailView
      timeZone={timeZone}
      detail={{
        ...detail,
        readiness: "not-ready",
        conditions: {
          ...detail.conditions,
          [key]: { status: "unmet", reasonCode, lastConfirmedAt: null },
        },
      }}
    />,
  );
  const failed = screen
    .getAllByRole("listitem")
    .filter((row) => row.textContent.includes("실패"));
  expect(failed).toHaveLength(1);
  expect(failed[0].textContent).toContain(text);
  expect(failed[0].textContent).toContain("확인 기록 없음");
});
it("조건을 합산하지 않고 서버의 준비 판정과 권장 조치를 그대로 사용한다", () => {
  render(
    <DetailView
      timeZone={timeZone}
      detail={{
        ...detail,
        readiness: "not-ready",
        priority: "urgent",
        recommendedAction: "최신 정보 확인",
      }}
    />,
  );
  expect(screen.getByText("미준비")).toBeTruthy();
  expect(screen.getByText("긴급")).toBeTruthy();
  expect(screen.getByText("최신 정보 확인")).toBeTruthy();
});
