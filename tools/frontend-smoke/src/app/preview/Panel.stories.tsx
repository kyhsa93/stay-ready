import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { Panel } from "./Panel";
const meta = { component: Panel, title: "CI/Panel" } satisfies Meta<
  typeof Panel
>;
export default meta;
type Story = StoryObj<typeof meta>;
export const Normal: Story = { args: { state: "normal" } };
export const Loading: Story = { args: { state: "loading" } };
export const Empty: Story = { args: { state: "empty" } };
export const ErrorState: Story = { args: { state: "error" } };
export const LongText: Story = { args: { state: "long" } };
export const ManyItems: Story = { args: { state: "many" } };
export const Modal: Story = { args: { state: "modal" } };
export const Urgent: Story = { args: { state: "urgent" } };
