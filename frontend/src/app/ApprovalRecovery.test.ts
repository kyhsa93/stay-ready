import { it, expect } from "vitest";
import { matchesApproval } from "./ApprovalRecovery";
import meta from "./RoomChange.stories";
it("승인 대상 네 항목이 모두 일치해야 한다", () => {
  const p = meta.args.change.proposals[0];
  const record = {
    changeId: "c",
    proposalId: p.id,
    roomId: p.roomId,
    expectedReservationVersion: 12,
    approvedAt: "2026-12-16T15:32:00+09:00",
    changeHref: "/api/v1/properties/ga/room-changes/c",
  };
  expect(matchesApproval(record, "c", p)).toBe(true);
  for (const change of [
    { changeId: "z" },
    { proposalId: "z" },
    { roomId: "z" },
    { expectedReservationVersion: 13 },
  ])
    expect(matchesApproval({ ...record, ...change }, "c", p)).toBe(false);
});
