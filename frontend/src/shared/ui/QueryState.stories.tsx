import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { useState } from "react";
import "@fontsource/noto-sans-kr/400.css";
import "@fontsource/noto-sans-kr/700.css";
import { arrivals, noCandidate, property, empty } from "../testing";
import { QueryState } from "./index";
type State = "loading" | "empty" | "failed" | "success" | "no_candidate";
function Example({ initial }: { initial: State }) {
  const [state, setState] = useState(initial);
  const arrival = arrivals.items[0];
  function recover() {
    setState("loading");
    setTimeout(() => setState("success"), 400);
  }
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
      }}
    >
      <h1 style={{ fontSize: 24 }}>지점 {property.name} · 입실 관리</h1>
      {state === "failed" && <QueryState state="failed" onRetry={recover} />}
      {state === "loading" && <QueryState state="loading" />}
      {state === "empty" && !empty.items.length && (
        <QueryState state="empty" onClear={recover} />
      )}
      {state === "no_candidate" && !noCandidate.proposals.length && (
        <QueryState state="no_candidate" reason="시설 고장" />
      )}
      {state === "success" && (
        <QueryState state="success">
          예약 {arrival.reservationId} · {arrival.roomId}호 준비 완료
        </QueryState>
      )}
    </main>
  );
}
const meta = { component: Example, title: "공통/조회 상태" } satisfies Meta<
  typeof Example
>;
export default meta;
type Story = StoryObj<typeof meta>;
export const Loading: Story = { args: { initial: "loading" } };
export const Empty: Story = { args: { initial: "empty" } };
export const Failed: Story = { args: { initial: "failed" } };
export const Recovered: Story = { args: { initial: "success" } };
export const NoCandidate: Story = { args: { initial: "no_candidate" } };
