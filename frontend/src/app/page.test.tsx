import { expect, it, vi } from "vitest";
import { fireEvent, render, screen } from "@testing-library/react";
import Home from "./page";
import ErrorBoundary from "./error";
it("선택한 지점의 예약만 표시한다", () => {
  render(<Home />);
  fireEvent.click(screen.getByRole("button", { name: /지점 가/ }));
  expect(screen.getByText("준비 완료")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: /지점 나/ }));
  expect(screen.queryByText("1203호")).toBeNull();
  expect(screen.getAllByRole("listitem")).toHaveLength(1);
});
it("오류 복구를 한 번 요청한다", () => {
  const reset = vi.fn();
  render(<ErrorBoundary reset={reset} />);
  fireEvent.click(screen.getByText("다시 시도"));
  expect(reset).toHaveBeenCalledTimes(1);
});
