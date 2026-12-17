import type { Page } from "@playwright/test";
export const recoveryCases = {
  put401: "인증 복구 필요",
  put403: "접근 불가",
  get401: "인증 복구 필요",
  get403: "접근 불가",
  conflict: "이 제안은 더 이상 유효하지 않습니다.",
  missing: "승인 미확인",
  unavailable: "승인 요청 미접수",
  superseded: "1205호 · 이전 승인 제안 대체됨",
  recorded: "1205호 승인 기록",
  mismatch: "승인 결과 미확인",
};
export async function mockRecovery(page: Page, mode: string) {
  const methods: string[] = [];
  let sent = false;
  await page.route("**/room-changes/fault", (route) => {
    if (!sent || !["conflict", "superseded"].includes(mode))
      return route.fallback();
    return route.fulfill({
      json: {
        reservationId: "fault",
        stage: "review",
        blockedReason: null,
        operations: [],
        proposals: [
          {
            id: "P",
            roomId: "r5",
            roomLabel: "1205호",
            expectedReservationVersion: 1,
            status: mode === "conflict" ? "invalidated" : "superseded",
          },
          {
            id: "Q",
            roomId: "r6",
            roomLabel: "1206호",
            expectedReservationVersion: 1,
            status: "pending",
          },
        ],
      },
    });
  });
  await page.route("**/proposals/P/approval", (route) => {
    const request = route.request();
    methods.push(request.method());
    const write = request.method() === "PUT";
    sent = true;
    const json = { code: "failure", message: "failure" };
    if (mode.startsWith("get") && write) return route.abort();
    if (/^(put|get)40[13]$/.test(mode))
      return route.fulfill({ status: Number(mode.slice(3)), json });
    if (mode === "conflict" || mode === "unavailable")
      return route.fulfill({ status: mode === "conflict" ? 409 : 503, json });
    if (mode !== "superseded" && write) return route.abort();
    if (mode === "missing") return route.fulfill({ status: 404, json });
    return route.fulfill({
      status: write ? 201 : 200,
      json: {
        changeId: "fault",
        proposalId: "P",
        roomId: mode === "mismatch" ? "r7" : "r5",
        expectedReservationVersion: 1,
        approvedAt: "2026-12-16T15:32:00+09:00",
        changeHref: "/api/v1/properties/ga/room-changes/fault",
      },
    });
  });
  return methods;
}
export async function recover(page: Page, mode: string) {
  const methods = await mockRecovery(page, mode);
  await page.getByRole("radio").check();
  await page.getByRole("button", { name: "승인 검토" }).click();
  await page.getByRole("button", { name: "승인", exact: true }).click();
  return methods;
}
