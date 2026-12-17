import { afterEach, expect, it, vi } from "vitest";
import { cleanup, render, screen, fireEvent } from "@testing-library/react";
import { Badge, ConfirmDialog, Table } from "./index";
afterEach(cleanup);
it.each([
  ["ready", "준비 완료", "일반 대기"],
  ["urgent", "미준비", "긴급"],
  ["watch", "미준비", "주의"],
] as const)("%s 판정과 우선순위를 분리한다", (tone, status, priority) => {
  render(
    <Table caption="예약 A">
      <tbody>
        <tr>
          <td>
            <Badge tone={tone === "ready" ? "ready" : "normal"}>{status}</Badge>
          </td>
          <td>
            <Badge tone={tone === "ready" ? "normal" : tone}>{priority}</Badge>
          </td>
        </tr>
      </tbody>
    </Table>,
  );
  expect(screen.getAllByRole("cell").map((cell) => cell.textContent)).toEqual([
    status,
    priority,
  ]);
});
it("요청 중 중복 승인과 닫기를 차단한다", () => {
  const confirm = vi.fn();
  render(
    <ConfirmDialog title="변경" trigger="열기" pending onConfirm={confirm}>
      예약 A
    </ConfirmDialog>,
  );
  const dialog = screen.getByRole("dialog", { hidden: true });
  fireEvent.click(screen.getByText("승인 요청 중"));
  expect(confirm).not.toHaveBeenCalled();
  expect(fireEvent(dialog, new Event("cancel", { cancelable: true }))).toBe(
    false,
  );
});
