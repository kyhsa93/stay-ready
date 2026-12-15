import { it, expect } from "vitest";
import { render, screen } from "@testing-library/react";
import Page from "./page";
it("renders the heading", () => {
  render(<Page />);
  expect(screen.getByRole("heading").textContent).toBe("검사 예시");
});
