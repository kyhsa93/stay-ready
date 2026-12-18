import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { Timeline } from "./History";
import "./style.css";
const row = {
  occurredAt: "2026-12-16T15:33:00+09:00",
  reason: null,
  operationKey: null,
  roomChangeId: "C",
};
const meta = {
  component: Timeline,
  title: "운영/처리 이력",
  args: {
    timeZone: "Asia/Seoul",
    items: [
      { ...row, kind: "access-grant", result: "blocked" },
      {
        ...row,
        kind: "access-revocation",
        result: "unknown",
        reason: "source-unavailable",
      },
    ],
  },
} satisfies Meta<typeof Timeline>;
export default meta;
export const Held: StoryObj<typeof meta> = {};
export const Cancelled: StoryObj<typeof meta> = {
  args: {
    items: [
      { ...row, kind: "reservation", result: "cancelled" },
      { ...row, kind: "room-proposal", result: "approved", reason: "1205호" },
    ],
  },
};
export const AssignmentEvent: StoryObj<typeof meta> = {
  args: {
    items: [
      {
        ...row,
        kind: "external-event",
        result: "received",
        roomChangeId: null,
        event: {
          eventId: "move-1",
          producer: "pms",
          receivedAt: row.occurredAt,
          reservationId: "A",
          eventType: "AssignmentChanged",
          roomId: "1305",
          previousRoomId: "1302",
          cleaned: null,
          inspected: null,
          outOfService: null,
        },
      },
    ],
  },
};
