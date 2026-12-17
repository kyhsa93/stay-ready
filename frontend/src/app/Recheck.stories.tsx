import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { Recheck } from "./Recheck";
import "./style.css";
const meta = {
  component: Recheck,
  title: "운영/재검사",
  args: { result: { status: "idle" }, submit: () => {} },
} satisfies Meta<typeof Recheck>;
export default meta;
export const Initial: StoryObj<typeof meta> = {};
export const Unknown: StoryObj<typeof meta> = {
  args: { result: { status: "unknown" } },
};
