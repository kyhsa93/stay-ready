import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { ChangeView } from "./RoomChange";
import "./style.css";
const meta = {
  component: ChangeView,
  title: "운영/객실 변경",
  args: {
    propertyId: "ga",
    changeId: "fault",
    reason: "고장",
    roomId: "1203",
    version: 12,
    onRefresh: () => {},
    change: {
      reservationId: "A",
      stage: "review",
      blockedReason: null,
      operations: [],
      proposals: [
        {
          id: "P",
          roomId: "r5",
          roomLabel: "1205호",
          expectedReservationVersion: 12,
          status: "pending",
        },
      ],
    },
  },
} satisfies Meta<typeof ChangeView>;
export default meta;
type Story = StoryObj<typeof meta>;
export const Review: Story = {};
function blocked(blockedReason: string): Story {
  return {
    args: {
      change: {
        ...meta.args.change,
        stage: "blocked",
        blockedReason,
        proposals: [],
      },
    },
  };
}
export const Empty = blocked("no-eligible-room");
export const Unverified = blocked("candidate-source-unknown");
export const Blocked = blocked("assignment-superseded");
export const Interrupted = { args: { stale: true } };
