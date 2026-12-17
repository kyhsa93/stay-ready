import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { Progress } from "./Progress";
import "./style.css";
const meta = {
  component: Progress,
  title: "운영/변경 진행",
  args: {
    timeZone: "Asia/Seoul",
    propertyId: "ga",
    changeId: "fault",
    onRefresh: () => {},
    change: {
      reservationId: "A",
      stage: "awaiting-confirmations",
      blockedReason: null,
      proposals: [],
      operations: [
        {
          kind: "access-revocation",
          status: "unknown",
          lastUpdatedAt: "2026-12-16T15:33:00+09:00",
        },
      ],
    },
  },
} satisfies Meta<typeof Progress>;
export default meta;
export const Unconfirmed: StoryObj<typeof meta> = {};
