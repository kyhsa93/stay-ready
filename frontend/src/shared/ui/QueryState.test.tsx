import { afterEach, it, expect } from "vitest";
import { cleanup, render, screen, fireEvent } from "@testing-library/react";
import stories from "./QueryState.stories";
afterEach(cleanup);
it.each([
  ["loading", "조회 중", "0건"],
  ["empty", "필터 해제", "다시 조회"],
  ["failed", "다시 조회", "예약이 없습니다"],
  ["success", "1203호 준비 완료", "조회 실패"],
  ["no_candidate", "대체 가능한 객실이 없습니다", "승인"],
] as const)(
  "%s 상태에서 허용된 정보만 보인다",
  (initial, required, forbidden) => {
    const { container } = render(<stories.component initial={initial} />);
    expect(container.textContent).toContain("지점 가");
    expect(container.textContent).toContain(required);
    expect(container.textContent).not.toContain(forbidden);
  },
);
it.each([
  ["failed", "다시 조회"],
  ["empty", "필터 해제"],
] as const)(
  "%s 상태에서 조회 중을 거쳐 정상 결과로 교체한다",
  async (initial, name) => {
    render(<stories.component initial={initial} />);
    fireEvent.click(screen.getByRole("button", { name }));
    expect(screen.getByRole("status").textContent).toBe("조회 중");
    expect(await screen.findByText("예약 A · 1203호 준비 완료")).toBeTruthy();
    expect(screen.queryByRole("alert")).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
  },
);
