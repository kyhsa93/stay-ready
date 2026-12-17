"use client";
import type { ReactNode } from "react";
import { Button } from "./Button";
import styles from "./query.module.css";

type Props =
  | { state: "loading" }
  | { state: "failed"; onRetry: () => void }
  | { state: "empty"; onClear: () => void }
  | { state: "no_candidate"; reason: string }
  | { state: "success"; children: ReactNode };

export function QueryState(props: Props) {
  if (props.state === "success")
    return <div role="status">{props.children}</div>;
  const failed = props.state === "failed";
  const blocked = props.state === "no_candidate";
  return (
    <div className={styles.panel} data-state={props.state}>
      <div role={failed ? "alert" : "status"}>
        {blocked && (
          <strong className={styles.urgent}>긴급 · {props.reason}</strong>
        )}
        {props.state === "loading" && "조회 중"}
        {props.state === "empty" && "조건에 맞는 예약이 없습니다"}
        {failed && "조회 실패 · 입실 정보를 불러오지 못했습니다"}
        {blocked && "대체 가능한 객실이 없습니다"}
      </div>
      {failed && <Button onClick={props.onRetry}>다시 조회</Button>}
      {props.state === "empty" && (
        <Button variant="secondary" onClick={props.onClear}>
          필터 해제
        </Button>
      )}
    </div>
  );
}
