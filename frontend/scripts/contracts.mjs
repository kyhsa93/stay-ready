import { readFile, writeFile, mkdir, readdir } from "node:fs/promises";
import { relative, resolve, join } from "node:path";
import { pathToFileURL } from "node:url";
import { discover } from "../../.github/rest/check.cjs";
import openapiTS, { astToString } from "openapi-typescript";

const root = resolve("../contracts");
const out = "src/shared/api/generated";
const write = process.argv.includes("--write");
const specs = discover(root);
const expected = new Map();
for (const spec of specs) {
  const file = relative(root, spec).replace(/\.(json|ya?ml)$/i, ".ts");
  if (expected.has(file)) throw Error("Duplicate contract output: " + file);
  expected.set(file, spec);
}
const existing = await readdir(out, { recursive: true }).catch((err) => {
  if (err.code === "ENOENT") return [];
  throw err;
});
for (const file of existing) {
  if (file.endsWith(".ts") && !expected.has(file))
    throw Error("Remove obsolete API types: " + file);
}
for (const [file, spec] of expected) {
  const text = astToString(await openapiTS(pathToFileURL(spec)), {
    formatOptions: { removeComments: true },
  });
  const dest = join(out, file);
  if (write) {
    await mkdir(resolve(dest, ".."), { recursive: true });
    await writeFile(dest, text);
  } else if ((await readFile(dest, "utf8").catch(() => null)) !== text) {
    throw Error(
      "API types out of date: " + dest + "; run npm run api:generate",
    );
  }
  console.log("API contract:", file);
}
if (!expected.size) console.log("::notice::No API contracts found.");
