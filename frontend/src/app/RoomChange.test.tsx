import { afterEach, it, expect } from "vitest";
import { cleanup, render, screen } from "@testing-library/react";
import { ChangeView } from "./RoomChange";
import meta from "./RoomChange.stories";
afterEach(cleanup);
const args = meta.args;
it.each(["invalidated", "superseded", "approved"] as const)(
  "만료된 제안을 숨긴다 %s",
  (status) => {
    render(
      <ChangeView
        {...args}
        change={{
          ...args.change,
          proposals: [{ ...args.change.proposals[0], status }],
        }}
      />,
    );
    expect(screen.queryByRole("radio")).toBeNull();
  },
);
it("기대 버전이 다르면 선택할 수 없다", () => {
  render(<ChangeView {...args} version={13} />);
  expect(screen.queryByRole("radio")).toBeNull();
});
it("둘째 밤 중복 배정과 후보를 구별한다", () => {
  render(<ChangeView {...args} reason="둘째 밤 중복 배정" />);
  expect(screen.getByText(/둘째 밤/)).toBeTruthy();
  expect(screen.getByRole("radio")).toBeTruthy();
});
