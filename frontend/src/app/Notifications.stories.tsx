import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { Bell } from "./Notifications";
import "./style.css";
const meta = {
  component: Bell,
  title: "운영/알림 센터",
  args: { count: 4, onClick: () => undefined },
} satisfies Meta<typeof Bell>;
export default meta;
export const Unread: StoryObj<typeof meta> = {};
export const Read: StoryObj<typeof meta> = { args: { count: 0 } };
