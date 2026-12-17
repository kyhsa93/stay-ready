import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { PropertyCards } from "./PropertyCards";
import { property } from "../shared/testing";
import ErrorBoundary from "./error";
import "./style.css";
const meta = {
  component: PropertyCards,
  title: "운영/입실 관리",
  args: { properties: [property, { ...property, id: "p2", name: "나" }] },
} satisfies Meta<typeof PropertyCards>;
export default meta;
type Story = StoryObj<typeof meta>;
export const PropertySelection: Story = {};
export const Failure: Story = {
  render: () => <ErrorBoundary reset={() => window.location.reload()} />,
};
