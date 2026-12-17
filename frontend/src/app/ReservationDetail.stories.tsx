import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import type { StayReady } from "@/shared/api";
import { DetailView } from "./ReservationDetail";
import "./style.css";

const met = {
  status: "met",
  reasonCode: null,
  lastConfirmedAt: "2026-12-16T15:29:00+09:00",
} as const;
const detail: StayReady.components["schemas"]["Detail"] = {
  reservationId: "A",
  checkInAt: "2026-12-16T16:00:00+09:00",
  roomId: "1203",
  readiness: "ready",
  priority: "normal",
  reasonCodes: [],
  reservationVersion: 1,
  activeRoomChangeId: null,
  lastCheckedAt: "2026-12-16T15:30:00+09:00",
  recommendedAction: null,
  conditions: {
    reservation: met,
    assignment: met,
    housekeeping: met,
    access: met,
    notice: met,
  },
};
const meta = {
  component: DetailView,
  title: "운영/예약 상세",
  args: { detail, timeZone: "Asia/Seoul" },
} satisfies Meta<typeof DetailView>;
export default meta;
type Story = StoryObj<typeof meta>;
export const Ready: Story = {};
export const Failed: Story = {
  args: {
    detail: {
      ...detail,
      readiness: "not-ready",
      priority: "watch",
      reasonCodes: ["inspection-incomplete"],
      recommendedAction: "객실 검수 요청",
      conditions: {
        ...detail.conditions,
        housekeeping: {
          ...met,
          status: "unmet",
          reasonCode: "inspection-incomplete",
        },
      },
    },
  },
};
export const Unknown: Story = {
  args: {
    detail: {
      ...detail,
      readiness: "not-ready",
      priority: "urgent",
      reasonCodes: ["source-unavailable"],
      recommendedAction: "이전 권한 회수 확인",
      conditions: {
        ...detail.conditions,
        access: {
          status: "unknown",
          reasonCode: "source-unavailable",
          lastConfirmedAt: "2026-12-16T15:26:00+09:00",
        },
      },
    },
  },
};
