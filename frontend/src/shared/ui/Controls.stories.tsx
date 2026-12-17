import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { expect, userEvent, waitFor, within } from "storybook/test";
import "@fontsource/noto-sans-kr/400.css";
import "@fontsource/noto-sans-kr/700.css";
import { Badge, Button, ConfirmDialog, Table } from "./index";

function Example({
  state,
}: {
  state: "ready" | "fault" | "cleaning" | "long" | "pending";
}) {
  const ready = state === "ready";
  const delay = state === "cleaning";
  const reason =
    state === "long"
      ? "정비확인대기".repeat(20)
      : ready
        ? "모든 조건 충족"
        : delay
          ? "객실 검수 대기"
          : "냉방기 고장";
  return (
    <main
      lang="ko"
      style={{
        fontFamily: "Noto Sans KR, sans-serif",
        color: "var(--sr-ink)",
        maxWidth: 960,
        margin: "24px auto",
        lineHeight: 1.5,
        wordBreak: "keep-all",
        overflowWrap: "anywhere",
      }}
    >
      <h1 style={{ fontSize: 24 }}>지점 가 · 입실 관리</h1>
      <Table caption="16시 입실 예정">
        <thead>
          <tr>
            <th scope="col">객실</th>
            <th scope="col">준비 여부</th>
            <th scope="col">우선순위</th>
          </tr>
        </thead>
        <tbody>
          <tr>
            <td>1203호</td>
            <td>
              <Badge tone={ready ? "ready" : "normal"}>
                {ready ? "준비 완료" : "미준비"}
              </Badge>
            </td>
            <td>
              <Badge tone={ready ? "normal" : delay ? "watch" : "urgent"}>
                {ready ? "일반 대기" : delay ? "주의" : "긴급"}
              </Badge>
            </td>
          </tr>
        </tbody>
      </Table>
      <p>{reason}</p>
      {ready || delay ? (
        <Button disabled>변경 불가</Button>
      ) : (
        <ConfirmDialog
          trigger="변경 확인"
          title="1205호로 변경할까요?"
          onConfirm={() => {}}
          pending={state === "pending"}
        >
          <strong>예약 A · 1203호 → 1205호</strong>
          <p>{reason}</p>승인 후에도 배정 변경과 이전 출입 권한 회수 확인이
          필요합니다.
        </ConfirmDialog>
      )}
    </main>
  );
}
const meta = { component: Example, title: "공통/운영 요소" } satisfies Meta<
  typeof Example
>;
export default meta;
type Story = StoryObj<typeof meta>;
export const Ready: Story = { args: { state: "ready" } };
export const Cleaning: Story = { args: { state: "cleaning" } };
export const LongReason: Story = { args: { state: "long" } };
export const Pending: Story = { args: { state: "pending" } };
export const Fault: Story = {
  args: { state: "fault" },
  play: async ({ canvasElement }) => {
    const canvas = within(canvasElement);
    const button = canvas.getByRole("button", { name: "변경 확인" });
    button.focus();
    await userEvent.keyboard("{Enter}");
    const cancel = canvas.getByRole("button", { name: "취소" });
    await expect(cancel).toHaveFocus();
    await userEvent.tab();
    await expect(canvas.getByRole("button", { name: "승인" })).toHaveFocus();
    await userEvent.tab();
    await expect(cancel).toHaveFocus();
    await userEvent.keyboard("{Escape}");
    await waitFor(() => expect(button).toHaveFocus());
  },
};
