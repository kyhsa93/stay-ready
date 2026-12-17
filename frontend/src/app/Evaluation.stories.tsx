import type { Meta, StoryObj } from "@storybook/nextjs-vite";
import { Results } from "./Evaluation";
import { sample } from "../../ui/evaluation";
import "./style.css";
const meta = {
  component: Results,
  title: "평가/운영 효과",
  args: { report: sample() },
} satisfies Meta<typeof Results>;
export default meta;
export const Comparison: StoryObj<typeof meta> = {};
export const Empty: StoryObj<typeof meta> = { args: { report: sample(true) } };
