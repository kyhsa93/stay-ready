import { render, screen, cleanup } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";
import { Timeline } from "./History";
import meta from "./History.stories";
afterEach(cleanup);
it("동시각 기록은 서버 순서와 지점 현지 시각으로 표시한다", () => {
  render(<Timeline {...meta.args} timeZone="UTC" />);
  const rows = screen.getAllByRole("listitem");
  expect(rows[0].textContent).toMatch(/06:33:00.*발급.*보류/);
  expect(rows[1].textContent).toMatch(/회수.*미확인.*원본 시스템 응답 없음/);
});
it("알 수 없는 사유는 코드 대신 확인 안내로 표시한다", () => {
  render(
    <Timeline
      {...meta.args}
      items={[
        {
          ...meta.args.items[0],
          kind: "custom-kind",
          result: "custom-result",
          reason: "custom-reason",
        },
      ]}
    />,
  );
  expect(screen.getByRole("listitem").textContent).toContain(
    "custom-kindcustom-result사유 확인 필요",
  );
});
it("수동 재검사와 실패를 구분한다", () => {
  const row = meta.args.items[0];
  render(
    <Timeline
      {...meta.args}
      items={["ready", "failed"].map((result) => ({
        ...row,
        kind: "recheck",
        result,
      }))}
    />,
  );
  const rows = screen.getAllByRole("listitem");
  expect(rows[0].textContent).toMatch(/수동 재검사.*준비 완료/);
  expect(rows[1].textContent).toMatch(/검사.*실패/);
});
