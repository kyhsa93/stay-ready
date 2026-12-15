module.exports = {
  ci: {
    collect: {
      url: ["http://127.0.0.1:3101/"],
      numberOfRuns: 1,
      startServerCommand: "npm run start -- --hostname 127.0.0.1 --port 3101",
      startServerReadyPattern: "Ready|ready|Local:",
      settings: { chromeFlags: "--no-sandbox --disable-dev-shm-usage" },
    },
    assert: {
      assertions: {
        "categories:performance": ["warn", { minScore: 0.8 }],
        "categories:accessibility": ["warn", { minScore: 0.9 }],
      },
    },
  },
};
