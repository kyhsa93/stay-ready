import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import Home from "./page";
import ErrorBoundary from "./error";
import "./style.css";
const meta = { component: Home, title: "운영/입실 관리" } satisfies Meta<
  typeof Home
>;
export default meta;
type Story = StoryObj<typeof meta>;
export const PropertySelection: Story = {};
export const Failure: Story = {
  render: () => <ErrorBoundary reset={() => window.location.reload()} />,
};
