import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { ArrivalRows } from "./ArrivalList";
import { arrivals } from "@/shared/testing";
import "./style.css";
const meta = {
  component: ArrivalRows,
  title: "운영/입실 예정",
  args: { rows: arrivals.items, propertyId: "ga", filters: {} },
} satisfies Meta<typeof ArrivalRows>;
export default meta;
type Story = StoryObj<typeof meta>;
export const Ready: Story = {};
export const Delayed: Story = {
  args: {
    rows: [
      {
        ...arrivals.items[0],
        priority: "urgent",
        readiness: "not-ready",
        reasonCodes: ["정비 확인 대기"],
      },
    ],
  },
};
