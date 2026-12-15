import { test, expect } from "@playwright/test";
import { inspectLayout } from "./layout";
test("detects overflow, clipped text, overlapping controls and broken images", async ({
  page,
}) => {
  await page.setContent(
    '<!doctype html><div style="width:200vw;height:1px"></div><p style="width:12px;overflow:hidden">overflow</p><button style="position:absolute">A</button><button style="position:absolute">B</button><img alt="x" src="data:,">',
  );
  expect(await inspectLayout(page)).toEqual(
    expect.arrayContaining([
      "page-overflow",
      expect.stringMatching(/^clipped:/),
      expect.stringMatching(/^overlap:/),
      "broken-image: x",
    ]),
  );
});
test("detects a dialog outside the screen", async ({ page }) => {
  await page.setContent(
    '<dialog open style="position:fixed;top:-50px">Dialog</dialog>',
  );
  expect(await inspectLayout(page)).toContain("dialog-outside");
});
