"use client";
import { useEffect, useState } from "react";
import { evaluation, type StayReady } from "@/shared/api";
import styles from "./evaluation.module.css";
type Report = StayReady.components["schemas"]["Report"];
const labels = {
  "on-time-readiness": "정시 준비 완료율",
  "review-time-reduction": "수동 확인 시간 감소율",
  "automatic-resolution": "자동 해결률",
  "miss-rate": "미탐률",
  "false-alarm-rate": "오탐률",
};
const percent = new Intl.NumberFormat("ko-KR", {
  style: "percent",
  maximumFractionDigits: 2,
});
function kindLabel(kind: string) {
  if (kind === "miss") return "미탐";
  if (kind === "false-alarm") return "오탐";
  if (["wrong-notice", "wrong-room", "wrong-room-notice"].includes(kind))
    return "오안내";
  return kind;
}
export function Results({ report }: { report: Report }) {
  return (
    <div className={styles.report}>
      <h2>
        {report.runId} · 표본 {report.sampleSize}건
      </h2>
      {!report.comparisons.length && <p>비교 결과가 없습니다.</p>}
      <div className="grid">
        {report.comparisons.map(
          ({ method, exceptionFraction, reviewSeconds, metrics }, i) => (
            <section key={i}>
              <table>
                <caption>
                  {method === "full-review" ? "전수 확인" : "예외 중심 확인"}
                </caption>
                <thead>
                  <tr>
                    <td colSpan={3}>
                      예외 비율 {percent.format(exceptionFraction)} · 건당 검토{" "}
                      {reviewSeconds}초
                    </td>
                  </tr>
                  <tr>
                    <th scope="col">지표</th>
                    <th scope="col">분자 / 분모</th>
                    <th scope="col">결과</th>
                  </tr>
                </thead>
                <tbody>
                  {(Object.keys(labels) as (keyof typeof labels)[]).map(
                    (key) => {
                      const { numerator, denominator, value } = metrics[key];
                      return (
                        <tr key={key}>
                          <th scope="row">{labels[key]}</th>
                          <td>
                            {numerator}/{denominator}
                          </td>
                          <td>
                            {denominator === 0 || value === null
                              ? "산출 불가"
                              : percent.format(value)}
                          </td>
                        </tr>
                      );
                    },
                  )}
                </tbody>
              </table>
            </section>
          ),
        )}
      </div>
      <h2>예약별 사례 · {report.cases.length}건</h2>
      <p>
        오안내{" "}
        {report.cases.filter((c) => kindLabel(c.kind) === "오안내").length}건 ·
        미탐 {report.cases.filter((c) => c.kind === "miss").length}건
      </p>
      {!report.cases.length && <p>기록된 사례가 없습니다.</p>}
      <div className="grid">
        {report.cases.map((c, i) => (
          <section key={i}>
            <strong>
              {kindLabel(c.kind)} · 예약 {c.reservationId}
            </strong>
            <div>기대 결과 · {c.expected}</div>
            <div>실제 결과 · {c.observed}</div>
            {c.problemId && <div>문제 {c.problemId}</div>}
            {c.noticeId && <div>안내 {c.noticeId}</div>}
            <time>{c.occurredAt}</time>
          </section>
        ))}
      </div>
    </div>
  );
}
export function Evaluation({ runId }: { runId: string }) {
  const [attempt, retry] = useState(0);
  const [result, setResult] =
    useState<Awaited<ReturnType<typeof evaluation>>>();
  useEffect(() => {
    const controller = new AbortController();
    void evaluation(runId, controller.signal).then((value) => {
      if (!controller.signal.aborted) setResult(value);
    });
    return () => controller.abort();
  }, [runId, attempt]);
  return (
    <>
      <h1>운영 방식별 효과 검증</h1>
      {!result ? (
        <p role="status">결과 조회 중</p>
      ) : result.report ? (
        <Results report={result.report} />
      ) : (
        <p role="alert">
          {[401, 403].includes(result.status)
            ? "평가 권한이 필요합니다."
            : result.status === 404
              ? "실행을 찾을 수 없습니다."
              : "결과를 불러오지 못했습니다."}
        </p>
      )}
      {result && (
        <button
          onClick={() => {
            setResult(undefined);
            retry(attempt + 1);
          }}
        >
          결과 다시 조회
        </button>
      )}
    </>
  );
}
