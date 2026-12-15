import "@fontsource/noto-sans-kr/400.css";
import styles from "./panel.module.css";

export const states = [
  "normal",
  "loading",
  "empty",
  "error",
  "long",
  "many",
  "modal",
  "urgent",
] as const;
type State = (typeof states)[number];
const labels: Record<State, string> = {
  normal: "점검 대기",
  loading: "불러오는 중",
  empty: "항목 없음",
  error: "연결 오류",
  long: "인수인계가 필요한 항목입니다. 다음 근무자에게 변경 내역과 확인 절차를 자세히 전달해 주세요.",
  many: "목록",
  modal: "확인 대기",
  urgent: "긴급 확인",
};
export function Panel({ state }: { state: State }) {
  const count =
    state === "many"
      ? 24
      : state === "empty" || state === "loading" || state === "error"
        ? 0
        : 2;
  return (
    <section className={styles.canvas}>
      <article className={styles.card}>
        <div className={styles.heading}>
          <span>UI 검사 예시</span>
          <span>{String(states.indexOf(state) + 1).padStart(2, "0")} / 08</span>
        </div>
        <h1>점검 목록</h1>
        <p
          role={state === "urgent" || state === "error" ? "alert" : "status"}
          className={styles[state]}
        >
          {labels[state]}
        </p>
        {count > 0 && (
          <ul>
            {Array.from({ length: count }, (_, i) => (
              <li key={i}>
                <span>점검 항목 {i + 1}</span>
                <span>확인 전</span>
              </li>
            ))}
          </ul>
        )}
        <button type="button" disabled={state === "loading"}>
          다시 확인
        </button>
      </article>
      {state === "modal" && (
        <div className={styles.overlay}>
          <div
            role="dialog"
            aria-modal="true"
            aria-label="변경 확인"
            className={styles.card}
          >
            <h2>변경 확인</h2>
            <p>목록을 다시 불러올까요?</p>
            <button type="button">확인</button>
          </div>
        </div>
      )}
    </section>
  );
}
