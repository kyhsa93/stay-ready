import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { SummaryView } from "./ReadinessSummary";
import "./style.css";
const summary = {
  localDate: "2026-12-16",
  asOf: "2026-12-16T15:30:00+09:00",
  total: 2,
  ready: 1,
  notReady: 1,
  urgent: 1,
};
const meta = {
  component: SummaryView,
  title: "운영/입실 준비 현황",
  args: { summary, timeZone: "Asia/Seoul", propertyId: "ga" },
} satisfies Meta<typeof SummaryView>;
export default meta;
type Story = StoryObj<typeof meta>;
export const Urgent: Story = {};
export const Waiting: Story = { args: { summary: { ...summary, urgent: 0 } } };
