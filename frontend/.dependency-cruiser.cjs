const layers = ["app", "widgets", "features", "entities", "shared"];
module.exports = {
  forbidden: [
    { name: "no-cycles", severity: "error", from: {}, to: { circular: true } },
    {
      name: "no-unresolved",
      severity: "error",
      from: {},
      to: { couldNotResolve: true },
    },
    ...layers.slice(1).map((layer, i) => ({
      name: layer + "-no-upward-imports",
      severity: "error",
      from: { path: "^src/" + layer + "/" },
      to: { path: "^src/(" + layers.slice(0, i + 1).join("|") + ")/" },
    })),
  ],
  options: {
    doNotFollow: { path: "node_modules" },
    tsConfig: { fileName: "tsconfig.json" },
    enhancedResolveOptions: {
      exportsFields: ["exports"],
      conditionNames: ["import", "node", "default"],
    },
    tsPreCompilationDeps: true,
  },
};
