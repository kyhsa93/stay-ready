import { existsSync } from "node:fs";
const fixture = existsSync(".ui-smoke");
const states = [
  "normal",
  "loading",
  "empty",
  "error",
  "long",
  "many",
  "modal",
  "urgent",
];
export const scenarios = fixture
  ? states.map((name) => ({
      name: "fixture-" + name,
      path: "/preview/" + name,
    }))
  : [{ name: "home", path: "/" }];
export const sizes = [
  [360, 800],
  [390, 844],
  [768, 1024],
  [1280, 720],
  [1440, 900],
  [1920, 1080],
] as const;
